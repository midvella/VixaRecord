package io.github.midvella.vixarecord

import io.github.midvella.vixarecord.domain.*
import io.github.midvella.vixarecord.capture.*
import org.junit.Assert.*
import org.junit.Test

class SelectionTest {
    private val phone = Frame(1080, 2400)
    private val landscape = Frame(2400, 1080)
    private val defaults = Selection(Profile(), 120f, limited = false)

    @Test fun rotationAndShadeKeepOneOutputSize() {
        val source = CaptureSize()
        assertEquals(phone, source.lock(phone))
        for (frame in listOf(Frame(1080, 2290), Frame(1080, 600), landscape, Frame(1800, 2050), phone)) {
            source.resize(frame.width, frame.height)
            assertEquals(phone, source.lock(frame))
        }
    }

    @Test fun singleAppUsesLatestValidBoundsBeforeStart() {
        val source = CaptureSize()
        source.resize(1080, 2400)
        source.resize(1100, 720)
        source.resize(0, 0)
        assertEquals(Frame(1100, 720), source.lock(phone))
        source.resize(720, 1100)
        assertEquals(Frame(1100, 720), source.lock(landscape))
    }

    @Test fun rotationDuringCountdownUsesDisplayAtStartWithoutAppBounds() {
        val source = CaptureSize()
        source.resize(0, 1080)
        assertEquals(landscape, source.lock(landscape))
        assertEquals(landscape, source.lock(phone))
    }

    @Test fun thermalAndSoftwareProfilesReduceWork() {
        val hot = Selection(Profile(), 120f, limited = true)
        assertEquals(720, hot.edge(true))
        assertEquals(30, hot.speed(true, 120, null, 60))
        assertEquals(30, defaults.speed(false, 120, null, null))
        assertEquals(60, defaults.speed(true, 120, null, 60))
        assertEquals(27, defaults.speed(true, 60, 27, null))
        assertEquals(24, defaults.speed(true, 24, null, 60))
    }

    @Test fun automaticPrefersHardwareAndChecksThroughput() {
        val avc = Encoding("avc", Codec.AVC, true, phone, 24, 8_000_000, false)
        val hevc = avc.copy(name = "hevc", codec = Codec.HEVC, fps = 60, guaranteed = true)
        assertEquals(hevc, defaults.ranked(listOf(avc, hevc)).first())
        assertEquals(avc, defaults.ranked(listOf(avc, hevc.copy(hardware = false))).first())
        assertEquals(avc, defaults.ranked(listOf(avc)).first())
    }

    @Test fun safeDefaultsDoNotOverrideManualValues() {
        val manual = Profile(codec = Codec.HEVC, fps = 90, shortEdge = 1080, mbps = 16,
            sampleRate = 44100, audioKbps = 192, sound = Sound.MIX, limitMinutes = 10, lockStop = true)
        val selector = Selection(manual, 60f, true)
        assertEquals(90, selector.speed(true, 120, 60, 60))
        assertEquals(1080, selector.edge(true))
        assertEquals(16_000_000, manual.bitrate(phone, 90))
        assertEquals(manual, manual.audioDefaults(48000, true))
        assertEquals(Profile(sound = Sound.MIX, limitMinutes = 10, lockStop = true), manual.automatic())
    }

    @Test fun automaticBitrateTracksSizeCodecAndAudioHardware() {
        val p = Profile()
        assertTrue(p.bitrate(phone,60) > p.bitrate(phone,30))
        assertTrue(p.bitrate(phone,60) > p.copy(codec = Codec.HEVC).bitrate(phone,60))
        assertEquals(44100, p.audioDefaults(44100, false).sampleRate)
        assertEquals(48000, p.audioDefaults(null, false).sampleRate)
        assertEquals(96, p.audioDefaults(48000, true).audioKbps)
    }

    @Test fun unrelatedErrorsNeverClaimTheDiskIsFull() {
        assertEquals(Problem.ENCODER, IllegalStateException().problemOr(Problem.ENCODER))
        assertEquals(Problem.PROJECTION, CaptureFailure(Problem.PROJECTION).problemOr(Problem.WRITE))
        assertEquals(Problem.NO_SPACE, Exception("write", Exception("ENOSPC")).problemOr(Problem.WRITE))
    }
}
