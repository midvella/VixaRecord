package io.github.midvella.vixarecord.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioManager
import android.media.Image
import android.media.ImageReader
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import io.github.midvella.vixarecord.R
import android.view.Display
import android.view.WindowManager
import io.github.midvella.vixarecord.domain.*
import io.github.midvella.vixarecord.storage.Clips
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

@Suppress("DEPRECATION")
fun Context.screen(): Frame {
    val wm = getSystemService(WindowManager::class.java)
    if (Build.VERSION.SDK_INT >= 30) {
        val bounds = wm.maximumWindowMetrics.bounds
        return Frame(bounds.width(), bounds.height())
    }
    val pixels = Point()
    wm.defaultDisplay.getRealSize(pixels)
    return Frame(pixels.x, pixels.y)
}

enum class Phase { READY, PREPARING, COUNTDOWN, LIVE, PAUSED, SAVING }
data class Status(
    val phase: Phase = Phase.READY,
    val seconds: Long = 0,
    val encoding: Encoding? = null,
    val replaySeconds: Int = 0
) {
    val size get() = encoding?.size
    val active get() = phase == Phase.LIVE || phase == Phase.PAUSED
}

/** All commands and platform callbacks are serialized on the capture handler. */
class Session(
    private val context: Context,
    private val worker: Handler,
    private val projection: MediaProjection,
    private val profile: Profile,
    private val controls: Controls,
    private val notice: (Int) -> Unit,
    private val report: (Status) -> Unit,
    private val saved: (Uri) -> Unit,
    private val muted: () -> Unit,
    private val ended: (Problem?) -> Unit
) : MediaProjection.Callback() {
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val dpi get() = context.resources.configuration.densityDpi
    private var output: VirtualDisplay? = null
    private val source = CaptureSize()
    private val clips = Clips(context)
    private var pending: Uri? = null
    private var part: Segment? = null
    private var status = Status(Phase.PREPARING)
    private var elapsed: Timeline? = null
    private var closed = false
    private var startAt = 0L
    private var retried = false
    private var audioWarning = false
    private var shot: ImageReader? = null
    private val shotTimeout = Runnable { guarded { endShot(); notice(R.string.shot_error) } }
    // One writer plus one queued tap. Snapshots share immutable samples with the ring.
    private val exports = if (controls.replaySeconds > 0)
        ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(1)) else null
    private val tick = Runnable { guarded { advance() } }

    private inline fun guarded(action: () -> Unit) {
        if (closed) return
        try { action() } catch (e: Exception) {
            Log.e("VixaRecord", "Capture stopped", e)
            stop(e.problemOr(Problem.ENCODER))
        }
    }

    fun start() = guarded {
        during(Problem.PROJECTION) {
            projection.registerCallback(this, worker)
            val screen = context.screen()
            output = checkNotNull(projection.createVirtualDisplay("VixaRecord", screen.width, screen.height,
                dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, worker))
        }
        startAt = SystemClock.elapsedRealtime() + profile.delay * 1000L
        worker.postDelayed(tick, if (Build.VERSION.SDK_INT >= 34 && profile.delay == 0) 220 else 0)
    }

    fun skip() = guarded {
        if (status.phase == Phase.COUNTDOWN) {
            worker.removeCallbacks(tick)
            startAt = 0
            advance()
        }
    }

    fun saveReplay() = guarded {
        if (!status.active || exports == null) return
        // The capture handler is the only producer. Stop also runs on this handler.
        if (exports.queue.remainingCapacity() == 0) {
            notice(R.string.saving)
            return
        }
        val clip = part?.snapshot()
        if (clip == null) {
            notice(R.string.buffer_empty)
            return
        }
        exports.execute {
            try {
                saved(clip.save(context, profile.pattern, controls.reserveMb))
                notice(R.string.saved)
            } catch (e: Exception) {
                Log.w("VixaRecord", "Replay export failed", e)
                notice(e.problemOr(Problem.WRITE).text)
            }
        }
    }

    /** Android allows one virtual display per consent. Borrow it for a single frame. */
    fun screenshot() = guarded {
        if (!status.active || shot != null) return
        val size = status.encoding!!.size
        val reader = ImageReader.newInstance(size.width, size.height, PixelFormat.RGBA_8888, 2)
        shot = reader
        reader.setOnImageAvailableListener({ guarded { takeShot(it) } }, worker)
        during(Problem.PROJECTION) { output!!.surface = reader.surface }
        worker.postDelayed(shotTimeout, 1500)
    }

    private fun takeShot(reader: ImageReader) {
        if (reader !== shot) return
        val picture = runCatching { reader.acquireLatestImage()?.use(::copy) }.getOrNull() ?: return
        endShot()
        Thread {
            notice(try {
                RecordingSpace(controls.reserveMb).check()
                clips.saveImage(picture, profile.pattern)
                R.string.shot_saved
            } catch (e: Exception) {
                Log.w("VixaRecord", "Screenshot failed", e)
                R.string.shot_error
            })
        }.start()
    }

    private fun copy(image: Image): Bitmap {
        val plane = image.planes[0]
        val padded = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        return Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
    }

    /** Return the display to the recording. */
    private fun endShot() {
        val reader = shot ?: return
        shot = null
        worker.removeCallbacks(shotTimeout)
        during(Problem.PROJECTION) {
            output!!.surface = if (status.phase == Phase.LIVE) part!!.surface else null
        }
        reader.close()
    }

    private fun advance() {
        val now = SystemClock.elapsedRealtime()
        if (now < startAt) {
            update(Status(Phase.COUNTDOWN, (startAt - now + 999) / 1000))
            worker.postDelayed(tick, (startAt - now - 1) % 1000 + 1)
            return
        }
        if (status.phase == Phase.COUNTDOWN) {
            // Remove the overlay on the UI thread before attaching the first surface.
            update(Status(Phase.PREPARING))
            context.mainExecutor.execute { worker.postDelayed(tick, 60) }
            return
        }
        try {
            if (part == null) open()
            part!!.pump()
        } catch (e: Exception) {
            val problem = e.problemOr(Problem.ENCODER)
            if (retried || pending != null || part?.wroteVideo == true || status.phase == Phase.PAUSED ||
                problem !in listOf(Problem.ENCODER, Problem.NO_FRAMES)) throw e
            retried = true
            val previous = part?.encoding?.name
            Log.w("VixaRecord", "Retrying startup with a lower load", e)
            detach()
            part?.discardStartup()
            part = null
            open(safe = true, avoid = previous)
        }

        val duration = elapsed!!.elapsed(SystemClock.elapsedRealtime()) / 1000
        if (profile.limitMinutes > 0 && duration >= profile.limitMinutes * 60) {
            stop()
            return
        }
        if (status.seconds != duration) update(status.copy(seconds = duration))
        val delay = when {
            status.phase == Phase.PAUSED -> 150L
            profile.cfr -> 2_000L / (status.encoding!!.fps * 3)
            else -> 1_000L / status.encoding!!.fps
        }
        worker.postDelayed(tick, delay.coerceIn(3L, if (status.phase == Phase.PAUSED) 150L else 12L))
    }

    private fun open(safe: Boolean = false, avoid: String? = null) {
        val power = context.getSystemService(PowerManager::class.java)
        val limited = safe || power.isPowerSaveMode ||
            power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
        val nativeRate = if (profile.sound == Sound.SILENT || profile.sampleRate != 0) null else runCatching {
            context.getSystemService(AudioManager::class.java)
                .getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
        }.getOrNull()
        val request = if (safe) profile.copy(codec = Codec.AVC, fps = 30, mbps = 0,
            shortEdge = if (profile.shortEdge in 1..720) profile.shortEdge else 720) else profile
        val refresh = displays.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f
        val selection = Selection(request.audioDefaults(nativeRate, limited), refresh, limited)
        val segment = Segment(controls, ::openRecording) {
            if (!audioWarning) {
                audioWarning = true
                muted()
            }
        }
        part = segment
        val picture = segment.begin(selection, source.lock(context.screen()), projection, avoid)
        val plan = picture.encoding
        during(Problem.PROJECTION) {
            output!!.resize(plan.size.width, plan.size.height, dpi)
            output!!.surface = segment.surface
        }
        if (elapsed == null) elapsed = Timeline(SystemClock.elapsedRealtime())
        update(Status(Phase.LIVE, status.seconds, plan))
    }

    // Each consent owns at most one output. Never reopen or truncate it on a retry.
    private fun openRecording(): MediaMuxer {
        check(exports == null && pending == null)
        val uri = clips.create(profile.pattern)
        pending = uri
        return checkNotNull(context.contentResolver.openFileDescriptor(uri, "rw")).use {
            MediaMuxer(it.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }
    }

    private fun finishRecording(): Uri? {
        try {
            part?.finish()
        } catch (e: Exception) {
            val uri = pending ?: throw e
            // Some muxers report a stop error after writing a usable index.
            if (part?.wroteVideo != true || !clips.hasVideoSample(uri)) {
                clips.delete(uri)
                throw e
            }
            Log.w("VixaRecord", "Recovered a completed MP4 after a muxer error", e)
        }
        val uri = pending ?: return null
        during(Problem.PUBLISH) { clips.publish(uri) }
        return uri
    }

    private fun detach() {
        during(Problem.PROJECTION) { output?.surface = null }
        dropShot()
    }

    private fun dropShot() {
        val reader = shot ?: return
        shot = null
        worker.removeCallbacks(shotTimeout)
        reader.close()
        notice(R.string.shot_error)
    }

    override fun onCapturedContentResize(width: Int, height: Int) {
        if (!closed) source.resize(width, height)
    }

    override fun onStop() = stop()

    fun pause() = guarded {
        if (status.phase == Phase.LIVE) {
            detach()
            part!!.pause()
            elapsed!!.pause(SystemClock.elapsedRealtime())
            update(status.copy(phase = Phase.PAUSED))
        }
    }

    fun resume() = guarded {
        if (status.phase == Phase.PAUSED) {
            dropShot()
            part!!.resume()
            during(Problem.PROJECTION) { output!!.surface = part!!.surface }
            elapsed!!.resume(SystemClock.elapsedRealtime())
            update(status.copy(phase = Phase.LIVE))
        }
    }

    fun stop(failure: Problem? = null) {
        if (closed) return
        closed = true
        worker.removeCallbacks(tick)
        update(status.copy(phase = Phase.SAVING))
        runCatching { projection.unregisterCallback(this) }
        runCatching { output?.release() }
        dropShot()
        val problem = try {
            val uri = finishRecording()?.also(saved)
            if (uri != null && failure != null && failure != Problem.RESERVE) Problem.INTERRUPTED else failure
        } catch (e: Exception) {
            Log.e("VixaRecord", "Finalization failed", e)
            val reason = e.problemOr(Problem.FINALIZE)
            if (reason == Problem.NO_FRAMES && failure != null) failure else reason
        }
        runCatching { projection.stop() }
        exports?.shutdown()
        exports?.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS)
        ended(problem)
    }

    private fun update(next: Status) {
        if (next != status) {
            status = next
            report(next.copy(replaySeconds = controls.replaySeconds))
        }
    }
}
