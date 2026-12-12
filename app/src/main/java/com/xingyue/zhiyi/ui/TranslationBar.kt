package com.xingyue.zhiyi.ui

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 译文结果操作条。仿 Screen Translate 的「结果框」操作区：
 * 朗读、复制、关闭。
 *
 * 单独做成一条悬浮条而不是塞进译文块里，是因为译文块必须贴合原文尺寸，
 * 放不下按钮；而操作条贴近屏幕底部，手指最容易够到。
 */
class TranslationBar(
    private val context: Context,
    private val panelAlpha: Int = 245,
    private val onSpeak: () -> Unit = {},
    private val onCopy: () -> Unit = {},
    private val onClose: () -> Unit = {}
) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val density = context.resources.displayMetrics.density
    private var barView: View? = null

    val isShowing: Boolean get() = barView != null

    fun show() {
        if (barView != null) return

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply {
                cornerRadius = 22f * density
                setColor(Color.argb(panelAlpha.coerceIn(0, 255), 0x1A, 0x1D, 0x24))
            }
        }

        row.addView(actionButton("朗读") { onSpeak() })
        row.addView(divider())
        row.addView(actionButton("复制") { onCopy() })
        row.addView(divider())
        row.addView(actionButton("关闭") { onClose() })

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(96)
        }

        runCatching { windowManager.addView(row, params) }
        barView = row
    }

    fun hide() {
        barView?.let { runCatching { windowManager.removeView(it) } }
        barView = null
    }

    private fun actionButton(text: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(dp(18), dp(10), dp(18), dp(10))
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun divider(): View = View(context).apply {
        setBackgroundColor(Color.parseColor("#33FFFFFF"))
        layoutParams = LinearLayout.LayoutParams(dp(1), dp(16))
    }

    private fun dp(value: Int): Int = (value * density).toInt()
}
