package io.github.midvella.vixarecord.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.graphics.Color
import android.widget.SeekBar
import android.widget.LinearLayout
import io.github.midvella.vixarecord.BuildConfig
import io.github.midvella.vixarecord.capture.Overlay
import io.github.midvella.vixarecord.R
import io.github.midvella.vixarecord.domain.*
import io.github.midvella.vixarecord.storage.Accent
import io.github.midvella.vixarecord.storage.Mode

enum class Option(val id: Int) {
    CFR(R.string.cfr), REPLAY(R.string.replay), RESERVE(R.string.reserve),
    BALL(R.string.ball), QUIET(R.string.quiet), TOUCH(R.string.touches), TILE(R.string.tile),
    SIZE(R.string.size), FPS(R.string.fps), CODEC(R.string.codec), BITRATE(R.string.bitrate),
    DIRECTION(R.string.direction), SOUND(R.string.sound), SAMPLE(R.string.sample), AAC(R.string.aac),
    DELAY(R.string.delay), LIMIT(R.string.timer), LOCK(R.string.lock), NAME(R.string.name),
    LANGUAGE(R.string.language), THEME(R.string.theme), ACCENT(R.string.accent), DYNAMIC(R.string.dynamic),
    SCALE(R.string.scale), FLOAT(R.string.float_nav), BACK(R.string.predictive), ABOUT(R.string.about)
}

private fun Studio.format(key: Option, option: Any): String {
    if (option is Boolean && key != Option.CODEC) return getString(if (option) R.string.on else R.string.off)
    return when (key) {
        Option.RESERVE -> "$option MB"
        Option.BALL -> if (option == 0) getString(R.string.off) else "$option%"
        Option.REPLAY -> if (option == 0) getString(R.string.normal) else getString(R.string.seconds, option as Int)
        Option.SIZE -> when (option) {
            Profile.AUTO_EDGE -> getString(R.string.automatic)
            0 -> getString(R.string.native_size)
            else -> "${option}p"
        }
        Option.FPS -> if (option == 0) getString(R.string.automatic) else "$option fps"
        Option.BITRATE -> if (option == 0) getString(R.string.automatic) else "$option Mbps"
        Option.CODEC -> (option as Codec).label.ifEmpty { getString(R.string.automatic) }
        Option.AAC -> if (option == 0) getString(R.string.automatic) else "$option kbps"
        Option.SAMPLE -> when (option) {
            0 -> getString(R.string.automatic)
            48000 -> "48 kHz"
            else -> "44.1 kHz"
        }
        Option.DELAY -> if (option == 0) getString(R.string.off) else getString(R.string.seconds, option as Int)
        Option.LIMIT -> if (option == 0) getString(R.string.off) else getString(R.string.minutes, option as Int)
        Option.NAME -> "${option}_HH-mm-ss"
        Option.SCALE -> "$option%"
        Option.LANGUAGE -> when (option) {
            "en" -> "English"
            "tr" -> "Türkçe"
            else -> getString(R.string.system)
        }
        Option.THEME -> getString(when (option) {
            Mode.DARK -> R.string.dark
            Mode.LIGHT -> R.string.light
            Mode.BLACK -> R.string.black
            else -> R.string.system
        })
        Option.ACCENT -> getString(when (option as Accent) {
            Accent.VIOLET -> R.string.violet
            Accent.BLUE -> R.string.blue
            Accent.GREEN -> R.string.green
            Accent.ORANGE -> R.string.orange
            Accent.PINK -> R.string.pink
        })
        Option.DIRECTION -> getString(when (option) {
            Direction.FOLLOW -> R.string.automatic
            Direction.UPRIGHT -> R.string.portrait
            else -> R.string.landscape
        })
        Option.SOUND -> getString(when (option) {
            Sound.SILENT -> R.string.silent
            Sound.VOICE -> R.string.voice
            Sound.DEVICE -> R.string.device
            Sound.MIX -> R.string.mix
            else -> R.string.separate
        })
        else -> option.toString()
    }
}

fun Studio.value(key: Option): String {
    val p = preferences.profile
    return format(key, when (key) {
        Option.CFR -> p.cfr
        Option.REPLAY -> preferences.controls.replaySeconds
        Option.RESERVE -> preferences.controls.reserveMb
        Option.BALL -> preferences.controls.bubbleOpacity
        Option.QUIET -> preferences.controls.quiet
        Option.TOUCH -> getString(R.string.system)
        Option.TILE -> getString(R.string.add)
        Option.SIZE -> p.shortEdge
        Option.FPS -> p.fps
        Option.CODEC -> p.codec
        Option.BITRATE -> p.mbps
        Option.DIRECTION -> p.direction
        Option.SOUND -> p.sound
        Option.SAMPLE -> p.sampleRate
        Option.AAC -> p.audioKbps
        Option.DELAY -> p.delay
        Option.LIMIT -> p.limitMinutes
        Option.LOCK -> p.lockStop
        Option.NAME -> p.pattern
        Option.THEME -> look.mode
        Option.ACCENT -> look.accent
        Option.LANGUAGE -> preferences.language(this)
        Option.DYNAMIC -> look.dynamic
        Option.FLOAT -> look.floating
        Option.SCALE -> look.scale
        Option.BACK -> look.predictive
        Option.ABOUT -> BuildConfig.VERSION_NAME
    })
}

fun Studio.setting(key: Option) {
    val p = preferences.profile
    fun <T : Any> pick(items: List<T>, current: T, hint: Int? = null, save: (T) -> Unit) {
        choose(key.id, items, current, {
            when (it as Any) {
                Sound.MIX -> getString(R.string.mixed_long)
                Sound.SEPARATE -> getString(R.string.separate_long)
                else -> format(key, it)
            }
        }, hint) { save(it); refresh() }
    }
    when (key) {
        Option.REPLAY -> pick(Controls.windows, preferences.controls.replaySeconds, R.string.replay_hint) {
            preferences.controls = preferences.controls.copy(replaySeconds = it)
        }
        Option.RESERVE -> pick(Controls.reserves, preferences.controls.reserveMb, R.string.reserve_hint) {
            preferences.controls = preferences.controls.copy(reserveMb = it)
        }
        Option.BALL -> pick(Controls.opacities, preferences.controls.bubbleOpacity, R.string.ball_hint) {
            Overlay.disarm()
            preferences.controls = preferences.controls.copy(bubbleOpacity = it)
            if (it > 0) overlayPermission()
        }
        Option.TOUCH -> touchSettings()
        Option.TILE -> addTile()
        Option.SIZE -> pick(Profile.resolutions, p.shortEdge, R.string.size_hint) { preferences.profile = p.copy(shortEdge = it) }
        Option.FPS -> pick(Profile.speeds, p.fps, R.string.fps_hint) { preferences.profile = p.copy(fps = it) }
        Option.CODEC -> pick(Codec.entries, p.codec, R.string.auto_hint) {
            preferences.profile = p.copy(codec = it)
        }
        Option.BITRATE -> pick(Profile.bitrates, p.mbps, R.string.auto_hint) { preferences.profile = p.copy(mbps = it) }
        Option.DIRECTION -> pick(Direction.entries, p.direction, R.string.direction_hint) { preferences.profile = p.copy(direction = it) }
        Option.SOUND -> pick(Sound.entries, p.sound, R.string.sound_hint) { preferences.profile = p.copy(sound = it) }
        Option.SAMPLE -> pick(Profile.sampleOptions, p.sampleRate) { preferences.profile = p.copy(sampleRate = it) }
        Option.AAC -> pick(Profile.audioRates, p.audioKbps) { preferences.profile = p.copy(audioKbps = it) }
        Option.DELAY -> pick(Profile.delays, p.delay) { preferences.profile = p.copy(delay = it) }
        Option.LIMIT -> pick(Profile.limits, p.limitMinutes, R.string.timer_hint) { preferences.profile = p.copy(limitMinutes = it) }
        Option.NAME -> pick(Profile.patterns, p.pattern) { preferences.profile = p.copy(pattern = it) }
        Option.THEME -> pick(Mode.entries, look.mode) { preferences.look = look.copy(mode = it) }
        Option.ACCENT -> pick(Accent.entries, look.accent, if (look.dynamic) R.string.accent_hint else null) {
            preferences.look = look.copy(accent = it, dynamic = false)
        }
        Option.LANGUAGE -> pick(listOf("", "tr", "en"), preferences.language(this)) {
            preferences.setLanguage(this, it)
            if (Build.VERSION.SDK_INT < 33) recreate()
        }
        Option.SCALE -> sheet(getString(key.id)) { dialog ->
            val text = label("${look.scale}%", 22, colors.accent, 700, Gravity.CENTER)
            add(text)
            val slider = SeekBar(this@setting).apply {
                min = 90
                max = 110
                progress = look.scale
                contentDescription = getString(key.id)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) { text.text = format(Option.SCALE, value) }
                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) = Unit
                })
            }
            add(slider, FULL, dp(68))
            add(button(getString(R.string.done)) {
                preferences.look = look.copy(scale = slider.progress)
                dialog.dismiss()
                refresh()
            })
        }
        Option.ABOUT -> about()
        else -> {
            when (key) {
                Option.CFR -> preferences.profile = p.copy(cfr = !p.cfr)
                Option.QUIET -> toggleQuiet()
                Option.LOCK -> preferences.profile = p.copy(lockStop = !p.lockStop)
                Option.DYNAMIC -> preferences.look = look.copy(dynamic = !look.dynamic)
                Option.FLOAT -> preferences.look = look.copy(floating = !look.floating)
                Option.BACK -> preferences.look = look.copy(predictive = !look.predictive)
                else -> Unit
            }
            updateSwitch(key)
        }
    }
}

private fun Studio.about() = sheet("VixaRecord  ${BuildConfig.VERSION_NAME}", getString(R.string.origin)) {
    fun url(title: String, address: String) {
        add(button(title) { open(Intent(Intent.ACTION_VIEW, Uri.parse(address))) })
        space(dp(9))
    }
    url(getString(R.string.source_link), getString(R.string.source))
    url("GPL-3.0-only", "https://www.gnu.org/licenses/gpl-3.0.html")
    add(section(R.string.licenses))
    add(label("VixaRecord — GPL-3.0-only\nKotlin stdlib · Android · Gradle Wrapper — Apache-2.0",
        14, colors.muted))
    space(dp(14))
    url("Apache License 2.0", "https://www.apache.org/licenses/LICENSE-2.0")
}

private fun Studio.bindSwitch(view: LinearLayout, key: Option) {
    val description = value(key)
    val active = description == getString(R.string.on)
    view.background = box(if (active) colors.accent else colors.muted, 18)
    view.gravity = Gravity.CENTER_VERTICAL or if (active) Gravity.END else Gravity.START
    view.contentDescription = description
}

fun Studio.settings() = stack().apply {
    add(header(getString(R.string.preferences)))
    val switches = mutableMapOf<Option, LinearLayout>()
    val automatic = button(getString(R.string.auto_setup)) {
        sheet(getString(R.string.auto_setup), getString(R.string.auto_hint)) { dialog ->
            add(button(getString(R.string.apply_auto)) {
                preferences.profile = preferences.profile.automatic()
                dialog.dismiss()
                refresh()
            })
        }
    }
    add(automatic)
    space(dp(8))
    val presets = button(getString(R.string.profiles)) { managePresets() }
    add(presets)
    fun group(title: Int, vararg keys: Option) {
        add(section(title))
        add(stack().apply {
            background = box(colors.card, 22)
            keys.forEach { key ->
                if (key == Option.DYNAMIC && Build.VERSION.SDK_INT < 31) return@forEach
                if (key == Option.BACK && Build.VERSION.SDK_INT < 34) return@forEach
                val selected = value(key)
                val toggle = key in listOf(Option.CFR, Option.QUIET, Option.LOCK, Option.FLOAT, Option.DYNAMIC, Option.BACK)
                add(stack(true).apply {
                    setPadding(dp(17), dp(13), dp(14), dp(13))
                    minimumHeight = dp(59)
                    add(label(getString(key.id), 15, weight = 550), 0, WRAP, 1f)
                    space(dp(5))
                    if (toggle) {
                        val switch = stack(true).apply {
                            setPadding(dp(4),0,dp(4),0)
                            add(View(this@settings).apply { background = box(Color.WHITE,16) },dp(18),dp(18))
                            bindSwitch(this, key)
                        }
                        switches[key] = switch
                        add(switch, dp(44), dp(26))
                    } else {
                        add(label(selected,14,colors.muted,500,Gravity.END).apply { maxWidth = dp(145) }, WRAP)
                        space(dp(6))
                        add(icon(Glyph.ARROW, colors.muted),dp(14),dp(14))
                    }
                }.tap {
                    setting(key)
                    switches[key]?.let { bindSwitch(it, key) }
                })
            }
        })
    }
    group(R.string.video, Option.SIZE, Option.FPS, Option.CODEC, Option.BITRATE, Option.DIRECTION, Option.CFR)
    add(showEstimate())
    add(label(getString(R.string.cfr_hint), 13, colors.muted).apply { setPadding(dp(12),dp(6),dp(12),0) })
    group(R.string.audio, Option.SOUND, Option.SAMPLE, Option.AAC)
    group(R.string.behavior, Option.REPLAY, Option.RESERVE, Option.DELAY, Option.LIMIT, Option.LOCK, Option.NAME)
    group(R.string.tools, Option.BALL, Option.QUIET, Option.TOUCH, Option.TILE)
    group(R.string.appearance, Option.LANGUAGE, Option.THEME, Option.ACCENT, Option.DYNAMIC, Option.SCALE, Option.FLOAT, Option.BACK)
    space(dp(16))
    val about = button(getString(R.string.about)) { about() }
    add(about)
    recolorSettings = {
        switches.forEach { (key, switch) -> bindSwitch(switch, key) }
        listOf(automatic, presets, about).forEach {
            it.background = box(colors.tint, 18)
            it.setTextColor(colors.accent)
        }
    }
}
