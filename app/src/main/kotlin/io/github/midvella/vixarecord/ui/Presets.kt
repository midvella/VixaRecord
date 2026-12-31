package io.github.midvella.vixarecord.ui

import android.text.InputFilter
import android.view.Gravity
import android.widget.EditText
import android.widget.HorizontalScrollView
import io.github.midvella.vixarecord.R
import io.github.midvella.vixarecord.domain.Profile
import io.github.midvella.vixarecord.domain.Sound
import io.github.midvella.vixarecord.storage.Preferences.Preset

private fun Studio.presets() = listOf(
    Preset("", getString(R.string.automatic), Profile()),
    Preset("", getString(R.string.economy), Profile(shortEdge = 720, fps = 30, mbps = 4)),
    Preset("", getString(R.string.game), Profile(shortEdge = 1080, fps = 60, sound = Sound.DEVICE)),
    Preset("", getString(R.string.editing), Profile(shortEdge = 1080, fps = 30, cfr = true, sound = Sound.SEPARATE))
) + preferences.presets

fun Studio.presetStrip() = HorizontalScrollView(this).apply {
    isHorizontalScrollBarEnabled = false
    val current = preferences.profile
    addView(stack(true).apply {
        presets().forEach { item ->
            val chosen = current == item.profile
            val tint = if (chosen) colors.accent else colors.card
            add(label(item.name, 14, if (chosen) colors.onAccent else colors.text, 600, Gravity.CENTER).apply {
                setPadding(dp(16), 0, dp(16), 0)
                background = box(tint, 20)
                isSelected = chosen
            }.tap {
                preferences.profile = item.profile
                refresh()
            }, WRAP, dp(42))
            space(dp(8))
        }
        add(button(getString(R.string.manage)) { managePresets() }, WRAP)
    })
}

fun Studio.managePresets() = sheet(getString(R.string.profiles), getString(R.string.profiles_hint)) { dialog ->
    add(button(getString(R.string.save_profile)) { dialog.dismiss(); editPreset(null) })
    presets().forEach { item ->
        val p = item.profile
        val size = when (p.shortEdge) {
            -1 -> getString(R.string.automatic)
            0 -> getString(R.string.native_size)
            else -> "${p.shortEdge}p"
        }
        val audio = getString(when (p.sound) {
            Sound.SILENT -> R.string.silent
            Sound.DEVICE -> R.string.device
            Sound.MIX -> R.string.mix
            Sound.SEPARATE -> R.string.separate
            Sound.VOICE -> R.string.voice
        })
        val fps = if (p.fps == 0) getString(R.string.automatic) else "${p.fps} fps"
        add(stack(true).apply {
            add(stack().apply {
                setPadding(0, dp(15), dp(6), dp(15))
                add(label(item.name, 16, weight = 650))
                space(dp(3))
                add(label("$size · $fps · $audio" + if (p.cfr) " · CFR" else "", 13, colors.muted))
            }.tap {
                preferences.profile = p
                dialog.dismiss()
                refresh()
            }, 0, WRAP, 1f)
            if (item.id.isNotEmpty()) add(button(getString(R.string.edit)) {
                dialog.dismiss()
                editPreset(item)
            }, WRAP)
        })
    }
}

private fun Studio.editPreset(item: Preset?) = sheet(getString(R.string.profiles), getString(R.string.edit_hint)) { dialog ->
    val name = EditText(this@editPreset).apply {
        setText(item?.name.orEmpty())
        setTextColor(colors.text)
        setHintTextColor(colors.muted)
        hint = getString(R.string.profile_name)
        filters = arrayOf(InputFilter.LengthFilter(32))
        setSingleLine()
    }
    add(name)
    space(dp(14))
    fun save(p: Profile) {
        val title = name.text.toString().trim()
        if (title.isBlank() || presets().any { it.name.equals(title, true) && it.id != item?.id }) {
            name.error = getString(R.string.profile_invalid)
            return
        }
        preferences.savePreset(title, p, item?.id)
        dialog.dismiss()
        refresh()
    }
    add(button(getString(if (item == null) R.string.save_profile else R.string.replace_profile)) {
        save(preferences.profile)
    })
    if (item != null) {
        space(dp(10))
        add(button(getString(R.string.rename)) { save(item.profile) })
        space(dp(10))
        add(button(getString(R.string.delete)) {
            sheet(getString(R.string.delete_profile, item.name)) { confirm ->
                add(button(getString(R.string.delete)) {
                    preferences.deletePreset(item)
                    confirm.dismiss()
                    dialog.dismiss()
                    refresh()
                })
            }
        }.apply { setTextColor(CORAL) })
    }
}
