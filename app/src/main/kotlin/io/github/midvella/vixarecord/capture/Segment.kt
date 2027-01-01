package io.github.midvella.vixarecord.capture

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import io.github.midvella.vixarecord.domain.*
import java.nio.ByteBuffer

private fun microseconds() = System.nanoTime() / 1000

/** Encoder and sample queues. Only the session can create or publish a recording. */
class Segment(controls: Controls, private val openFile: () -> MediaMuxer, private val muted: () -> Unit) {
    private var picture: Picture? = null
    private val space = RecordingSpace(controls.reserveMb)
    private val replay = controls.replaySeconds.takeIf { it > 0 }?.let {
        ReplayWindow(it, ReplayWindow.budget(Runtime.getRuntime().maxMemory()))
    }
    private var fixed: FixedFrames? = null
    private var outputCadence: Cadence? = null
    private var still: ByteBuffer? = null
    private val stillInfo = MediaCodec.BufferInfo()
    private var nextSync = 1_000_000L
    val surface get() = fixed?.surface ?: checkNotNull(picture).surface
    val encoding get() = picture?.encoding
    private val tracks = mutableListOf<Track>()
    private var file: MediaMuxer? = null
    private var started = false
    var wroteVideo = false
        private set
    private lateinit var videoClock: VideoClock
    private lateinit var time: Timeline
    private val early = ArrayDeque<Packet>()
    private var pendingBytes = 0

    private class Track(val codec: MediaCodec, val audio: Audio? = null) {
        val video get() = audio == null
        val info = MediaCodec.BufferInfo()
        var format: MediaFormat? = null
        var index = -1
        var previous = -1L
        var done = false
        var failed = false
        val ready get() = format != null && previous >= 0 && !failed
    }
    private data class Packet(val track: Track, val bytes: ByteBuffer, val info: MediaCodec.BufferInfo)

    fun begin(selection: Selection, source: Frame, projection: MediaProjection, avoid: String?): Picture {
        val profile = selection.profile
        val image = during(Problem.ENCODER) { Picture.open(selection, source, avoid, replay != null) }
        picture = image
        tracks += Track(image.encoder)
        if (profile.cfr) {
            if (image.encoding.hardware) {
                fixed = FixedFrames(image.encoding)
                fixed!!.connect(image.surface)
            }
            outputCadence = Cadence(image.encoding.fps)
        }
        if (replay == null) space.check()
        profile.sound.inputs.forEach { sound ->
            try {
                val audio = Audio.open(profile, projection, sound)
                tracks += Track(audio.encoder, audio)
            } catch (e: Exception) {
                Log.w("VixaRecord", "Cannot start $sound", e)
                muted()
            }
        }
        time = Timeline(microseconds())
        videoClock = VideoClock(time)
        return image
    }

    private fun disable(track: Track, error: Exception? = null) {
        if (track.failed) return
        track.failed = true
        track.done = true
        Log.w("VixaRecord", "Audio input unavailable", error)
        runCatching { track.audio?.close() }
        muted()
    }

    private inline fun process(track: Track, operation: () -> Unit) {
        if (track.failed) return
        try {
            operation()
        } catch (e: Exception) {
            if (track.video || e is CaptureFailure) throw e
            disable(track, e)
        }
    }

    fun pause() {
        time.pause(microseconds())
        tracks.forEach { process(it) { it.audio?.setRunning(false) } }
    }

    fun resume() {
        pump()
        videoClock.resume()
        runCatching {
            picture!!.encoder.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        }
        tracks.forEach { process(it) { it.audio?.setRunning(true) } }
        time.resume(microseconds())
    }

    fun snapshot(): ReplayClip? {
        if (!started || replay == null) return null
        val samples = replay.snapshot(time.elapsed(microseconds()))
        if (samples.isEmpty()) return null
        return ReplayClip(tracks.filter { it.index >= 0 }.map { checkNotNull(it.format) }, samples)
    }

    fun pump() {
        if (!time.paused) {
            val now = time.elapsed(microseconds())
            if (replay != null && now >= nextSync) {
                nextSync = now + 1_000_000L
                runCatching {
                    picture!!.encoder.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
                }
            }
            fixed?.render(now)
        }
        tracks.forEach { track ->
            process(track) {
                if (!time.paused) track.audio?.feed(time.elapsed(microseconds()))
                drain(track)
            }
        }
        if (!time.paused) emitStill(time.elapsed(microseconds()))
        if (!started) {
            val elapsed = time.elapsed(microseconds())
            startFile(force = elapsed >= 1_500_000 || pendingBytes >= 8 * 1024 * 1024)
            if (!started && elapsed >= 6_000_000) throw CaptureFailure(Problem.NO_FRAMES)
        }
    }

    // Android cannot remove a track after addTrack(). Wait for real samples and
    // omit a stalled AAC input instead of throwing away a usable video stream.
    private fun startFile(force: Boolean) {
        if (started || !tracks.first().ready) return
        if (!force && tracks.any { !it.ready && !it.failed }) return
        tracks.filter { !it.ready }.forEach { disable(it) }
        // No MediaStore row at all during countdown, codec fallback or a frameless start.
        if (replay == null) file = during(Problem.OPEN_FILE) { openFile() }
        during(Problem.WRITE) {
            tracks.filter { it.ready }.forEachIndexed { index, track ->
                track.index = if (replay != null) index else checkNotNull(file).addTrack(checkNotNull(track.format))
            }
            file?.start()
            started = true
            while (early.isNotEmpty()) {
                val packet = early.removeFirst()
                if (packet.track.index >= 0) write(packet.track, packet.bytes, packet.info)
            }
            pendingBytes = 0
        }
    }

    private fun drain(track: Track) {
        val codec = track.codec
        val info = track.info
        repeat(16) {
            if (track.done) return
            when (val slot = codec.dequeueOutputBuffer(info, 0)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> return
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> if (!started) track.format = codec.outputFormat
                else -> if (slot >= 0) {
                    try {
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) track.done = true
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 &&
                            (!track.video || !time.paused || fixed != null)) {
                            val buffer = checkNotNull(codec.getOutputBuffer(slot))
                            if (track.video && outputCadence != null && fixed == null) {
                                // Never duplicate a dependent P/B frame. The all-intra contract
                                // is checked on each output, including after a resume.
                                if (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME == 0)
                                    throw CaptureFailure(Problem.ENCODER)
                                val copy = still?.takeIf { it.capacity() >= info.size }
                                    ?: ByteBuffer.allocateDirect(info.size).also { still = it }
                                copy.clear()
                                copy.put(buffer).flip()
                                return@repeat
                            }
                            val pts = if (track.video) outputCadence?.frame() ?: videoClock.next(info.presentationTimeUs, microseconds())
                                else info.presentationTimeUs
                            track.previous = maxOf(pts, track.previous + 1)
                            info.presentationTimeUs = track.previous
                            accept(track, buffer, info)
                        }
                    } finally {
                        codec.releaseOutputBuffer(slot, false)
                    }
                }
            }
        }
    }

    private fun emitStill(until: Long) {
        val frame = still ?: return
        val clock = checkNotNull(outputCadence)
        val track = tracks.first()
        while (clock.nextUs <= until) {
            track.previous = clock.frame()
            stillInfo.set(0, frame.limit(), track.previous, MediaCodec.BUFFER_FLAG_KEY_FRAME)
            accept(track, frame.duplicate(), stillInfo)
        }
    }

    private fun accept(track: Track, buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (started) return write(track, buffer, info)
        pendingBytes += info.size
        if (pendingBytes > 16 * 1024 * 1024) throw CaptureFailure(Problem.NO_FRAMES)
        val copy = ByteBuffer.allocateDirect(info.size)
        copy.put(buffer).flip()
        early += Packet(track, copy, MediaCodec.BufferInfo().apply {
            set(0, info.size, info.presentationTimeUs, info.flags)
        })
    }

    private fun write(track: Track, buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (replay != null) {
            val bytes = ByteArray(info.size)
            buffer.duplicate().apply { position(info.offset); limit(info.offset + info.size) }.get(bytes)
            replay.add(Sample(track.index, info.presentationTimeUs,
                track.video && info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0, bytes))
        } else {
            space.check(info.size)
            during(Problem.WRITE) { file!!.writeSampleData(track.index, buffer, info) }
        }
        if (track.video) wroteVideo = true
    }

    private fun flush(until: Long) {
        runCatching { picture!!.encoder.signalEndOfInputStream() }
        val end = SystemClock.elapsedRealtime() + 2000
        val pending = tracks.filter { !it.video && !it.done }.toMutableList()
        while (tracks.any { !it.done } && SystemClock.elapsedRealtime() < end) {
            pending.removeAll { track ->
                var queued = false
                process(track) {
                    val slot = track.codec.dequeueInputBuffer(0)
                    if (slot >= 0) {
                        track.codec.queueInputBuffer(slot, 0, 0, time.elapsed(microseconds()),
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        queued = true
                    }
                }
                queued || track.failed
            }
            tracks.forEach { track -> process(track) { drain(track) } }
            emitStill(until)
            startFile(force = pending.isEmpty() && tracks.filter { !it.video }.all { it.done })
            SystemClock.sleep(3)
        }
    }

    // A failed first encoder can still have samples queued. Never publish them on retry.
    fun discardStartup() {
        check(file == null && !wroteVideo)
        release()
    }

    private fun release() {
        runCatching { file?.release() }
        runCatching { fixed?.close() }
        runCatching { picture?.close() }
        tracks.filterNot { it.failed }.forEach { runCatching { it.audio?.close() } }
    }

    fun finish() {
        try {
            if (!::time.isInitialized || replay != null) return
            if (file != null && !started) throw CaptureFailure(Problem.WRITE)
            // Some codecs reject EOS after Android revokes the projection. Already
            // written frames still need their MP4 index, even when draining fails.
            val until = time.elapsed(microseconds())
            val drainError = try { flush(until); null } catch (e: Exception) {
                Log.w("VixaRecord", "Could not drain the final samples", e)
                e
            }
            startFile(force = true)
            if (!wroteVideo) throw CaptureFailure(drainError?.problemOr(Problem.NO_FRAMES) ?: Problem.NO_FRAMES)
            // A static or hidden app can stop submitting frames. Set the last frame's
            // duration in the MP4 without encoding duplicates or including paused time.
            val video = tracks.first()
            if (outputCadence == null && drainError == null && until > video.previous) {
                video.info.set(0, 0, until, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                runCatching { file!!.writeSampleData(video.index, ByteBuffer.allocateDirect(1), video.info) }
                    .onFailure { Log.w("VixaRecord", "Could not set final frame duration", it) }
            }
            during(Problem.FINALIZE) { file!!.stop() }
        } finally {
            release()
        }
    }
}
