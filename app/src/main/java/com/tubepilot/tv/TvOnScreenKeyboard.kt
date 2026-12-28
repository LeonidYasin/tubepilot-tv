package com.tubepilot.tv

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.content.ContextCompat

/**
 * Lightweight built-in Russian (ЙЦУКЕН) / English (QWERTY) / Digits virtual D-Pad keyboard
 * for Android TV boxes whose system IME lacks Russian layout or switches poorly in modals.
 */
object TvOnScreenKeyboard {

    private enum class LayoutMode { RU, EN, NUM }

    private val RU_ROWS = listOf(
        listOf("й", "ц", "у", "к", "е", "н", "г", "ш", "щ", "з", "х", "ъ"),
        listOf("ф", "ы", "в", "а", "п", "р", "о", "л", "д", "ж", "э", "?"),
        listOf("я", "ч", "с", "м", "и", "т", "ь", "б", "ю", "ё", ",", ".")
    )

    private val EN_ROWS = listOf(
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p", "?"),
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l", ",", "."),
        listOf("z", "x", "c", "v", "b", "n", "m", "-", "/", ":", "!")
    )

    private val NUM_ROWS = listOf(
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
        listOf(":", ";", "-", "+", "=", "(", ")", "\"", "«", "»"),
        listOf("?", "!", ".", ",", "%", "#", "@", "_", "/", "—")
    )

    fun build(
        context: Context,
        target: EditText,
        onSubmit: (() -> Unit)? = null
    ): LinearLayout {
        val dm = context.resources.displayMetrics
        val keyH = (32 * dm.density).toInt()
        val gap = (3 * dm.density).toInt()
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (4 * dm.density).toInt(), 0, (2 * dm.density).toInt())
        }
        var currentMode = LayoutMode.RU

        fun insertIntoTarget(text: String) {
            val editable = target.text
            val start = target.selectionStart.coerceAtLeast(0).coerceAtMost(editable.length)
            val end = target.selectionEnd.coerceAtLeast(0).coerceAtMost(editable.length)
            val lo = minOf(start, end)
            val hi = maxOf(start, end)
            editable.replace(lo, hi, text)
            val nextPos = (lo + text.length).coerceAtMost(target.text.length)
            target.setSelection(nextPos)
        }

        fun backspaceTarget() {
            val editable = target.text
            val start = target.selectionStart.coerceAtLeast(0).coerceAtMost(editable.length)
            val end = target.selectionEnd.coerceAtLeast(0).coerceAtMost(editable.length)
            if (start != end) {
                val lo = minOf(start, end)
                editable.delete(lo, maxOf(start, end))
                target.setSelection(lo.coerceAtMost(target.text.length))
            } else if (start > 0) {
                editable.delete(start - 1, start)
                target.setSelection((start - 1).coerceAtLeast(0))
            } else if (editable.isNotEmpty()) {
                editable.delete(editable.length - 1, editable.length)
            }
        }

        lateinit var renderRows: () -> Unit

        fun makeKey(label: String, weight: Float = 1f, highlightColor: Int? = null, onClick: () -> Unit): Button {
            return Button(context).apply {
                text = label
                isAllCaps = false
                textSize = 13f
                gravity = Gravity.CENTER
                minWidth = 0
                minHeight = 0
                setPadding(0, 0, 0, 0)
                setBackgroundResource(R.drawable.tv_button_bg)
                setTextColor(highlightColor ?: ContextCompat.getColor(context, R.color.tv_text_primary))
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(0, keyH, weight).apply {
                    marginStart = gap / 2
                    marginEnd = gap / 2
                }
                setOnClickListener { onClick() }
            }
        }

        renderRows = {
            container.removeAllViews()
            val rows = when (currentMode) {
                LayoutMode.RU -> RU_ROWS
                LayoutMode.EN -> EN_ROWS
                LayoutMode.NUM -> NUM_ROWS
            }
            val firstRowButtons = mutableListOf<View>()
            rows.forEachIndexed { rIdx, keys ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = gap }
                }
                keys.forEach { ch ->
                    val btn = makeKey(ch, weight = 1f) { insertIntoTarget(ch) }
                    if (rIdx == 0) firstRowButtons += btn
                    row.addView(btn)
                }
                container.addView(row)
            }

            // Bottom action row: Lang switch, Space, Backspace, Clear, Submit
            val bottom = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val nextLangLbl = when (currentMode) {
                LayoutMode.RU -> "🌐 EN"
                LayoutMode.EN -> "🌐 123"
                LayoutMode.NUM -> "🌐 АБВ"
            }
            val focusCyan = ContextCompat.getColor(context, R.color.tv_focus)
            val okGreen = ContextCompat.getColor(context, R.color.tv_success)
            val subGray = ContextCompat.getColor(context, R.color.tv_text_secondary)

            bottom.addView(makeKey(nextLangLbl, weight = 1.6f, highlightColor = focusCyan) {
                currentMode = when (currentMode) {
                    LayoutMode.RU -> LayoutMode.EN
                    LayoutMode.EN -> LayoutMode.NUM
                    LayoutMode.NUM -> LayoutMode.RU
                }
                renderRows()
                (container.getChildAt(container.childCount - 1) as? LinearLayout)?.getChildAt(0)?.requestFocus()
            })
            bottom.addView(makeKey("Пробел", weight = 3.2f) { insertIntoTarget(" ") })
            bottom.addView(makeKey("⌫ Стереть", weight = 1.8f) { backspaceTarget() })
            bottom.addView(makeKey("Очистить", weight = 1.6f, highlightColor = subGray) {
                target.setText("")
            })
            if (onSubmit != null) {
                bottom.addView(makeKey("✅ Отправить", weight = 2.0f, highlightColor = okGreen) {
                    onSubmit()
                })
            }
            container.addView(bottom)
        }

        renderRows()
        return container
    }
}
