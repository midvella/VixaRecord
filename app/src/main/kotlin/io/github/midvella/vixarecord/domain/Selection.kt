package io.github.midvella.vixarecord.domain

/** The same decision rules are used with measured capabilities and with test devices. */
data class Encoding(
    val name: String,
    val codec: Codec,
    val hardware: Boolean,
    val size: Frame,
    val fps: Int,
    val bits: Int,
    val guaranteed: Boolean
)

class Selection(val profile: Profile, val refresh: Float, val limited: Boolean) {
    fun edge(hardware: Boolean): Int = when {
        profile.shortEdge != Profile.AUTO_EDGE -> profile.shortEdge
        limited || !hardware -> 720
        else -> 1440
    }

    fun speed(hardware: Boolean, supported: Int, measured: Int?, guaranteed: Int?): Int {
        val request = profile.targetRate(refresh)
        if (profile.fps != 0) return minOf(supported, request)
        val budget = if (limited || !hardware) 30 else 60
        val realistic = guaranteed ?: measured ?: budget
        return minOf(budget, request, supported, realistic.coerceAtLeast(1))
    }

    // Prefer the requested format, then hardware able to sustain a usable frame rate.
    // Compare both codecs before falling back to smaller resolutions or software.
    fun ranked(plans: List<Encoding>): List<Encoding> = plans.sortedWith(
        compareByDescending<Encoding> { it.codec == profile.codec }
            .thenByDescending { it.hardware }
            .thenByDescending { it.fps >= minOf(profile.targetRate(refresh), 30) }
            .thenByDescending { minOf(it.size.width, it.size.height) }
            .thenByDescending { it.fps }
            .thenByDescending { it.guaranteed }
            .thenByDescending { it.codec == Codec.AVC }
    )
}

/** Use the last valid app bounds during consent/countdown, then keep one encoder surface. */
class CaptureSize {
    private var frame: Frame? = null
    private var locked = false

    fun resize(width: Int, height: Int) {
        if (!locked && width > 0 && height > 0) frame = Frame(width, height)
    }

    fun lock(display: Frame): Frame {
        locked = true
        return frame ?: display.also { frame = it }
    }
}
