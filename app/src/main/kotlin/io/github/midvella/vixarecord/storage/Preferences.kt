package io.github.midvella.vixarecord.storage

import android.content.Context
import android.os.Build
import android.os.LocaleList
import android.app.LocaleManager
import android.content.res.Configuration
import io.github.midvella.vixarecord.domain.Controls
import io.github.midvella.vixarecord.domain.Codec
import io.github.midvella.vixarecord.domain.Direction
import io.github.midvella.vixarecord.domain.Profile
import io.github.midvella.vixarecord.domain.Sound
import java.util.Locale

enum class Mode { SYSTEM, LIGHT, DARK, BLACK }
/** Shades for light and dark backgrounds. */
enum class Accent(val day: Int, val night: Int) {
    VIOLET(0xFF6741CC.toInt(), 0xFFC0A8FF.toInt()),
    BLUE(0xFF1D5FC4.toInt(), 0xFF9EC5FF.toInt()),
    GREEN(0xFF1A6E45.toInt(), 0xFF8FDDB0.toInt()),
    ORANGE(0xFF9C4500.toInt(), 0xFFFFB884.toInt()),
    PINK(0xFFAD2469.toInt(), 0xFFFFA8CF.toInt())
}
enum class Order { NEWEST, LARGEST, LONGEST }
data class Look(
    val mode: Mode = Mode.SYSTEM,
    val accent: Accent = Accent.VIOLET,
    val dynamic: Boolean = false,
    val floating: Boolean = false,
    val predictive: Boolean = false,
    val scale: Int = 100
)

class Preferences(context: Context) {
    private val file = context.getSharedPreferences("studio", Context.MODE_PRIVATE)
    private fun <T> read(key: String, options: List<T>, fallback: T = options.first()): T =
        options.firstOrNull { it.toString() == file.getString(key, null) } ?: fallback

    private fun load(prefix: String): Profile {
        fun <T> read(key: String, options: List<T>, fallback: T = options.first()) =
            this.read(prefix + key, options, fallback)
        return Profile(
            sound = read("audio", Sound.entries),
            sampleRate = read("hz", Profile.sampleOptions),
            audioKbps = read("aac", Profile.audioRates),
            codec = read("codec", Codec.entries, if (file.getBoolean(prefix + "hevc", false)) Codec.HEVC else Codec.AUTO),
            shortEdge = read("size", Profile.resolutions),
            fps = read("fps", Profile.speeds),
            mbps = read("video", Profile.bitrates),
            direction = read("rotation", Direction.entries),
            delay = read("delay", Profile.delays, 3),
            lockStop = file.getBoolean(prefix + "lock", false),
            pattern = read("date", Profile.patterns),
            limitMinutes = read("minutes", Profile.limits),
            cfr = file.getBoolean(prefix + "cfr", false)
        )
    }

    private fun store(prefix: String, value: Profile) =
        file.edit().putString(prefix + "audio", value.sound.name)
                .putString(prefix + "hz", value.sampleRate.toString()).putString(prefix + "aac", value.audioKbps.toString())
                .putString(prefix + "codec", value.codec.name).remove(prefix + "hevc").putString(prefix + "size", value.shortEdge.toString())
                .putString(prefix + "fps", value.fps.toString()).putString(prefix + "video", value.mbps.toString())
                .putString(prefix + "rotation", value.direction.name).putString(prefix + "delay", value.delay.toString())
                .putBoolean(prefix + "lock", value.lockStop).putString(prefix + "date", value.pattern)
                .putString(prefix + "minutes", value.limitMinutes.toString()).putBoolean(prefix + "cfr", value.cfr)


    var profile: Profile
        get() = load("")
        set(value) { store("", value).apply() }

    data class Preset(val id: String, val name: String, val profile: Profile)
    val presets get() = file.all.keys.filter { it.startsWith("preset.") && it.endsWith(".name") }
        .sorted().map { key ->
            val prefix = key.removeSuffix("name")
            Preset(prefix, file.getString(key, "").orEmpty(), load(prefix))
        }

    fun savePreset(name: String, value: Profile, id: String? = null) {
        val prefix = id ?: "preset.${java.util.UUID.randomUUID()}."
        store(prefix, value).putString(prefix + "name", name).apply()
    }

    fun deletePreset(preset: Preset) {
        val edit = file.edit()
        file.all.keys.filter { it.startsWith(preset.id) }.forEach { edit.remove(it) }
        edit.apply()
    }

    var controls: Controls
        get() = Controls(read("replay", Controls.windows), read("reserve", Controls.reserves),
            read("bubble", Controls.opacities), file.getBoolean("quiet", false))
        set(value) {
            file.edit().putString("replay", value.replaySeconds.toString())
                .putString("reserve", value.reserveMb.toString())
                .putString("bubble", value.bubbleOpacity.toString())
                .putBoolean("quiet", value.quiet).apply()
        }

    var look: Look
        get() = Look(
            read("mode", Mode.entries), read("accent", Accent.entries), file.getBoolean("dynamic", false),
            file.getBoolean("float", false), file.getBoolean("back", false),
            file.getInt("scale", 100).coerceIn(90, 110)
        )
        set(value) {
            file.edit().putString("mode", value.mode.name).putString("accent", value.accent.name)
                .putBoolean("dynamic", value.dynamic)
                .putBoolean("float", value.floating).putBoolean("back", value.predictive)
                .putInt("scale", value.scale).apply()
        }
    var sort: Order
        get() = read("order", Order.entries)
        set(value) { file.edit().putString("order", value.name).apply() }

    fun language(context: Context): String = if (Build.VERSION.SDK_INT >= 33)
        context.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags()
    else file.getString("locale", "").orEmpty()

    fun setLanguage(context: Context, tag: String) {
        if (Build.VERSION.SDK_INT >= 33)
            context.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        else file.edit().putString("locale", tag).apply()
    }

    companion object {
        fun localized(base: Context): Context {
            if (Build.VERSION.SDK_INT >= 33) return base
            val tag = Preferences(base).language(base)
            if (tag.isEmpty()) return base
            return base.createConfigurationContext(Configuration(base.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(tag))
            })
        }
    }
}
