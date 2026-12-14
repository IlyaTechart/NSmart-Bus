package rs.trecker

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

enum class AccessibilityRole {
    BUTTON,
    SWITCH,
    TAB,
    SEARCH,
    LIST_ITEM,
    DIALOG,
}

enum class AccessibilityState(val wireValue: String) {
    SELECTED("selected"),
    UNSELECTED("not selected"),
    ENABLED("enabled"),
    DISABLED("disabled"),
    BUSY("busy"),
    EXPANDED("expanded"),
    COLLAPSED("collapsed"),
}

object Ui {
    val GREEN = Color.rgb(23, 102, 85)
    val TEXT = Color.rgb(32, 61, 51)
    val MUTED = Color.rgb(83, 103, 94)
    val GOLD = Color.rgb(128, 92, 31)
    val BG = Color.rgb(245, 247, 244)

    private val fonts = mutableMapOf<Boolean, Typeface>()

    private fun font(context: Context, bold: Boolean = false): Typeface = fonts.getOrPut(bold) {
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            val weight = if (bold) 700 else 500
            Typeface.Builder(context.assets, "Manrope.ttf")
                .setFontVariationSettings("'wght' $weight")
                .setWeight(weight)
                .build()
        } else Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun text(
        context: Context,
        value: String,
        size: Float = 14f,
        color: Int = TEXT,
        bold: Boolean = false,
    ): TextView =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
            typeface = font(context,bold)
        }

    fun column(context: Context, padding: Int = 0): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }

    fun row(context: Context): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

    fun button(context: Context, value: String, action: () -> Unit): Button =
        Button(context).apply {
            typeface = font(context)
            text = value
            isAllCaps = false
            minWidth = dp(context, 48f)
            minimumWidth = dp(context, 48f)
            minHeight = dp(context, 48f)
            minimumHeight = dp(context, 48f)
            contentDescription = value
            textSize = 13f
            setTextColor(GREEN)
            background = rounded(Color.rgb(237, 243, 231), 12f, context)
            setOnClickListener { action() }
        }

    fun rounded(
        color: Int,
        radius: Float,
        context: Context,
        stroke: Int? = null,
    ): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(context, radius).toFloat()
            stroke?.let { setStroke(dp(context, 1f), it) }
        }

    fun accessibility(view: View, label: String, state: AccessibilityState, role: AccessibilityRole? = null) {
        view.contentDescription = label
        view.isFocusable = true
        view.isSelected = state == AccessibilityState.SELECTED
        view.isEnabled = state != AccessibilityState.DISABLED
        if (android.os.Build.VERSION.SDK_INT >= 30) view.stateDescription = state.wireValue
        else view.contentDescription = "$label, ${state.wireValue}"
        if (role != null) {
            view.accessibilityDelegate =
                object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(
                        host: View,
                        info: android.view.accessibility.AccessibilityNodeInfo,
                    ) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className =
                            when (role) {
                                AccessibilityRole.BUTTON -> android.widget.Button::class.java.name
                                AccessibilityRole.SWITCH -> android.widget.Switch::class.java.name
                                AccessibilityRole.TAB -> android.widget.Button::class.java.name
                                AccessibilityRole.SEARCH -> android.widget.EditText::class.java.name
                                AccessibilityRole.LIST_ITEM -> android.widget.Button::class.java.name
                                AccessibilityRole.DIALOG -> android.app.Dialog::class.java.name
                            }
                        info.isSelected = state == AccessibilityState.SELECTED
                        info.isEnabled = state != AccessibilityState.DISABLED
                    }
                }
        }
    }

    fun decorative(view: View) {
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun contrastRatio(background: Int, foreground: Int): Double {
        fun channel(value: Int): Double {
            val c = value / 255.0
            return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }
        fun luminance(color: Int): Double =
            0.2126 * channel(Color.red(color)) +
                0.7152 * channel(Color.green(color)) +
                0.0722 * channel(Color.blue(color))
        val light = maxOf(luminance(background), luminance(foreground))
        val dark = minOf(luminance(background), luminance(foreground))
        return (light + 0.05) / (dark + 0.05)
    }

    fun params(
        width: Int = LinearLayout.LayoutParams.MATCH_PARENT,
        height: Int = LinearLayout.LayoutParams.WRAP_CONTENT,
    ): LinearLayout.LayoutParams = LinearLayout.LayoutParams(width, height)

    fun View.margins(left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0) {
        (layoutParams as? LinearLayout.LayoutParams)?.setMargins(left, top, right, bottom)
    }
}
