package com.xingyue.zhiyi.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.xingyue.zhiyi.core.Box

/**
 * 框选层：全屏半透明遮罩，手指拖出矩形，选中的地方挖空让用户看清原文。
 * 松手即回调选区（屏幕坐标），太小则视为取消。
 */
class RegionSelector(
    private val context: Context,
    private val onSelected: (Box) -> Unit,
    private val onCancelled: () -> Unit = {}
) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var selectorView: SelectorView? = null

    fun show() {
        if (selectorView != null) return
        val view = SelectorView(context)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        windowManager.addView(view, params)
        selectorView = view
    }

    fun hide() {
        selectorView?.let { runCatching { windowManager.removeView(it) } }
        selectorView = null
    }

    val isShowing: Boolean get() = selectorView != null

    private inner class SelectorView(context: Context) : View(context) {

        private val density = resources.displayMetrics.density

        private var startX = 0f
        private var startY = 0f
        private var currentX = 0f
        private var currentY = 0f
        private var dragging = false

        /**
         * 窗口在屏幕上的位置。
         *
         * 悬浮窗并不一定从 (0,0) 开始：MIUI 等 ROM 会把它压在状态栏下面
         * （实测 frame=[0,78][1080,2358]），而截图是整屏 1080×2400。
         * 不补偿的话，框选的 y 会比真实屏幕坐标少 78，翻译出来的内容整体上移。
         */
        private val windowLocation = IntArray(2)

        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
        }
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 14f * resources.displayMetrics.scaledDensity
            textAlign = Paint.Align.CENTER
        }
        private val hintBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B3000000")
        }

        private fun selectionRect(): RectF? {
            if (!dragging) return null
            val l = minOf(startX, currentX)
            val t = minOf(startY, currentY)
            val r = maxOf(startX, currentX)
            val b = maxOf(startY, currentY)
            if (r - l < 1f || b - t < 1f) return null
            return RectF(l, t, r, b)
        }

        override fun onDraw(canvas: Canvas) {
            val rect = selectionRect()

            canvas.save()
            // 把选区从遮罩里挖掉，让用户看清要翻译的原文（API 26+）
            if (rect != null) canvas.clipOutRect(rect)
            canvas.drawColor(Color.parseColor("#66000000"))
            canvas.restore()

            if (rect != null) {
                canvas.drawRoundRect(rect, 4f * density, 4f * density, borderPaint)
            }

            val hint = "拖动框选要翻译的区域，松手即翻"
            val textY = statusBarHeight() + 64f * density
            val halfText = hintPaint.measureText(hint) / 2f
            val padH = 14f * density
            val padV = 8f * density
            canvas.drawRoundRect(
                RectF(
                    width / 2f - halfText - padH,
                    textY - hintPaint.textSize - padV,
                    width / 2f + halfText + padH,
                    textY + padV
                ),
                10f * density,
                10f * density,
                hintBgPaint
            )
            canvas.drawText(hint, width / 2f, textY, hintPaint)
        }

        private fun statusBarHeight(): Float {
            val id = resources.getIdentifier("status_bar_height", "dimen", "android")
            return if (id > 0) resources.getDimensionPixelSize(id).toFloat() else 0f
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    currentX = event.x
                    currentY = event.y
                    dragging = true
                    invalidate()
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    currentX = event.x
                    currentY = event.y
                    invalidate()
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    // 必须先取矩形再清 dragging：selectionRect() 依赖 dragging 判断，
                    // 顺序反了会永远拿到 null，框选就会一直"取消"
                    val rect = selectionRect()
                    dragging = false
                    val valid = rect != null &&
                        rect.width() > 40f * density &&
                        rect.height() > 20f * density

                    val result = if (valid && rect != null) {
                        // 转成屏幕坐标：加上窗口自身的偏移
                        getLocationOnScreen(windowLocation)
                        Box(
                            rect.left + windowLocation[0],
                            rect.top + windowLocation[1],
                            rect.right + windowLocation[0],
                            rect.bottom + windowLocation[1]
                        )
                    } else null

                    // 先移除视图再回调，避免在事件分发中移除自身
                    post {
                        hide()
                        if (result != null) onSelected(result) else onCancelled()
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
