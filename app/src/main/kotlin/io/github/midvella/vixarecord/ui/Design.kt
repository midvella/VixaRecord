package io.github.midvella.vixarecord.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.*
import android.widget.*
import io.github.midvella.vixarecord.R
import io.github.midvella.vixarecord.storage.Look
import io.github.midvella.vixarecord.storage.Mode
import kotlin.math.roundToInt

const val FULL = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
const val PAPER = 0xFFF7F6FA.toInt()
const val CORAL = 0xFFFF6556.toInt()
const val INK = 0xFF1B1828.toInt()

class Palette(context: Context, look: Look) {
    val night = when (look.mode) {
        Mode.DARK, Mode.BLACK -> true
        Mode.LIGHT -> false
        Mode.SYSTEM -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
    private val black = look.mode == Mode.BLACK
    val canvas = if (black) Color.BLACK else if (night) 0xFF100F15.toInt() else PAPER
    val card = if (black) 0xFF141318.toInt() else if (night) 0xFF211F2A.toInt() else Color.WHITE
    val text = if (night) 0xFFFAF8FF.toInt() else INK
    val muted = if (night) 0xFFB8B4C8.toInt() else 0xFF696577.toInt()
    val line = if (night) 0xFF373441.toInt() else 0xFFEDEBF2.toInt()
    val accent = if (Build.VERSION.SDK_INT >= 31 && look.dynamic) {
        context.getColor(if (night) android.R.color.system_accent1_200 else android.R.color.system_accent1_700)
    } else if (night) look.accent.night else look.accent.day
    val onAccent = if (night) INK else Color.WHITE
    val tint = (accent and 0x00FFFFFF) or 0x1B000000
}

fun Studio.dp(value: Int) = (value * resources.displayMetrics.density * look.scale / 100).roundToInt()
fun Studio.box(color: Int, radius: Int) = GradientDrawable().apply {
    cornerRadius = dp(radius).toFloat()
    setColor(color)
}

fun Studio.stack(horizontal: Boolean = false, center: Boolean = false) = LinearLayout(this).apply {
    orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
    gravity = if (center) Gravity.CENTER else if (horizontal) Gravity.CENTER_VERTICAL else Gravity.START
}
fun LinearLayout.add(view: View, w: Int = FULL, h: Int = WRAP, weight: Float = 0f) {
    addView(view, LinearLayout.LayoutParams(w, h, weight))
}
fun LinearLayout.space(px: Int) = add(Space(context), px, px)
fun LinearLayout.flex() = add(Space(context), 0, 0, 1f)

fun Studio.label(
    value: String, sp: Int = 15, color: Int = colors.text,
    weight: Int = 450, align: Int = Gravity.START
) = TextView(this).apply {
    text = value
    setTextColor(color)
    textSize = sp * look.scale / 100f
    typeface = Typeface.create(Typeface.SANS_SERIF, weight, false)
    gravity = align or Gravity.CENTER_VERTICAL
    includeFontPadding = false
}

fun <T : View> T.tap(description: String? = null, action: () -> Unit): T = apply {
    if (description != null) contentDescription = description
    isFocusable = true
    setOnClickListener { action() }
    foreground = RippleDrawable(ColorStateList.valueOf(0x227B67C4), null, ColorDrawable(Color.WHITE))
    if (background is GradientDrawable) clipToOutline = true
}

fun Studio.button(title: String, action: () -> Unit) =
    label(title, 14, colors.accent, 650, Gravity.CENTER).apply {
        minHeight = dp(46)
        setPadding(dp(12), 0, dp(12), 0)
        background = box(colors.tint, 18)
    }.tap(action = action)

fun Studio.header(title: String, trailing: View? = null) = stack(true).apply {
    add(label(title, 28, weight = 750).apply { letterSpacing = -0.035f }, 0, dp(64), 1f)
    trailing?.let { add(it, WRAP) }
}

fun Studio.section(title: Int) = label(getString(title), 15, colors.muted, 650).apply {
    setPadding(dp(4), dp(22), 0, dp(9))
}

fun Studio.sheet(title: String, hint: String? = null, content: LinearLayout.(Dialog) -> Unit) {
    val dialog = Dialog(this, android.R.style.Theme_Material_Dialog_NoActionBar)
    val body = stack().apply {
        val pad = dp(22)
        setPadding(pad, dp(12), pad, pad)
        add(stack(true, true).apply {
            add(View(this@sheet).apply { background = box(colors.line, 8) }, dp(42), dp(5))
        })
        space(dp(20))
        add(label(title, 23, weight = 750))
        if (hint != null) {
            space(dp(10))
            add(label(hint, 14, colors.muted).apply { setLineSpacing(dp(3).toFloat(), 1f) })
        }
        space(dp(16))
        content(dialog)
    }
    dialog.setContentView(ScrollView(this).apply {
        addView(body)
        background = box(colors.card, 28)
        clipToOutline = true
    })
    dialog.window!!.apply {
        setGravity(Gravity.BOTTOM)
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setLayout(minOf(resources.displayMetrics.widthPixels, dp(560)), WRAP)
        setDimAmount(0.46f)
    }
    dialog.show()
}

fun <T> Studio.choose(title: Int, items: List<T>, current: T, names: (T) -> String,
                      hint: Int? = null, select: (T) -> Unit) {
    sheet(getString(title), hint?.let { getString(it) }) { dialog ->
        items.forEach { option ->
            val active = option == current
            add(stack(true).apply {
                minimumHeight = dp(54)
                background = box(if (active) colors.tint else Color.TRANSPARENT, 16)
                setPadding(dp(16), dp(8), dp(16), dp(8))
                add(label(names(option), 16, if (active) colors.accent else colors.text, if (active) 650 else 450), 0, WRAP, 1f)
                if (active) add(icon(Glyph.CHECK, colors.accent), dp(22), dp(22))
                isSelected = active
            }.tap { dialog.dismiss(); select(option) })
        }
    }
}
