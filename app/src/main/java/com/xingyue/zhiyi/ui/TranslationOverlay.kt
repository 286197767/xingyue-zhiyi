package com.xingyue.zhiyi.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.xingyue.zhiyi.core.Box

/**
 * 覆盖层：在原文字的位置上覆盖译文，并支持点词查义、逐条删除。
 *
 * 交互：
 *  - 点词 → onWordTap（查词典）
 *  - 点块右上角的 × → 删掉这一条译文
 *  - 点空白 → onOutsideTap（关掉整层）
 *
 * 视觉上刻意做轻：半透明深底 + 细高光描边，块体贴合文字，不糊成一大片。
 */
class TranslationOverlay(
    private val context: Context,
    private val panelAlpha: Int = 230,
    private val onWordTap: (OverlayWord) -> Unit = {},
    private val onOutsideTap: () -> Unit = {},
    private val onItemRemoved: () -> Unit = {}
) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var overlayView: OverlayView? = null

    val isShowing: Boolean get() = overlayView != null

    fun show(items: List<OverlayItem>) {
        val view = overlayView ?: createView().also { overlayView = it }
        view.setItems(items)
    }

    fun hide() {
        overlayView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        overlayView = null
    }

    fun isEmpty(): Boolean = overlayView?.itemCount() == 0

    private fun createView(): OverlayView {
        val view = OverlayView(context)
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
        return view
    }

    /** 译文块：屏幕坐标的框 + 译文 + 该区域内的词（用于点词查义） */
    data class OverlayItem(
        val box: Box,
        val translated: String,
        val source: String = "",
        val words: List<OverlayWord> = emptyList()
    )

    /** 词：屏幕坐标的框 + 原文，点击后拿它去查词典 */
    data class OverlayWord(val text: String, val box: Box)

    companion object {
        /** 长按多久进入划选 */
        private const val LONG_PRESS_MS = 380L
    }

    private inner class OverlayView(context: Context) : View(context) {

        private val items = mutableListOf<OverlayItem>()

        private val density = context.resources.displayMetrics.density

        private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(panelAlpha.coerceIn(0, 255), 0x0D, 0x14, 0x20)
        }
        private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
        }
        private val deleteBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CC0A0D14")
        }
        private val deleteIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D9FFFFFF")
            style = Paint.Style.STROKE
            strokeWidth = 1.4f * density
            strokeCap = Paint.Cap.ROUND
        }

        private val rect = RectF()
        private val padding = 5f * density
        private val deleteRadius = 9f * density
        private val deleteHitRadius = 15f * density

        private val touchSlop = 12f * density
        private var downX = 0f
        private var downY = 0f

        /**
         * 悬浮窗在屏幕上的实际位置。
         * MIUI 把悬浮窗压在状态栏下方（实测 frame=[0,78]），而 OCR 给的是整屏坐标，
         * 所以绘制要平移回来、触摸要加上偏移，否则译文整体偏下、点词也点不准。
         */
        private val windowLocation = IntArray(2)

        // 划选状态：长按后拖动可以框住多个词，松手整组查询
        private var selecting = false
        private var selStartX = 0f
        private var selStartY = 0f
        private var selEndX = 0f
        private var selEndY = 0f
        private val handler = android.os.Handler(android.os.Looper.getMainLooper())
        private val longPress = Runnable {
            selecting = true
            selEndX = selStartX
            selEndY = selStartY
            invalidate()
        }
        private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#332E7DFF")
        }
        private val selectionStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            color = Color.parseColor("#992E7DFF")
        }
        private val selRect = RectF()

        fun setItems(newItems: List<OverlayItem>) {
            items.clear()
            items.addAll(newItems)
            invalidate()
        }

        fun itemCount(): Int = items.size

        override fun onDraw(canvas: Canvas) {
            if (items.isEmpty()) return

            val scaled = resources.displayMetrics.scaledDensity

            // OCR 给的是整屏坐标，画布是窗口坐标，先平移对齐
            getLocationOnScreen(windowLocation)
            canvas.save()
            canvas.translate(-windowLocation[0].toFloat(), -windowLocation[1].toFloat())

            items.forEach { item ->
                rect.set(item.box.left, item.box.top, item.box.right, item.box.bottom)
                rect.inset(-padding, -padding)

                canvas.drawRoundRect(rect, 4f * density, 4f * density, bubblePaint)

                val maxWidth = rect.width().toInt().coerceAtLeast(1)
                val maxHeight = rect.height().toInt().coerceAtLeast(1)
                val layout = fitLayout(item.translated, maxWidth, maxHeight, scaled) ?: return@forEach

                canvas.save()
                canvas.translate(rect.left, rect.top + (rect.height() - layout.height) / 2f)
                layout.draw(canvas)
                canvas.restore()

                // 右上角删除按钮
                val cx = rect.right - deleteRadius
                val cy = rect.top + deleteRadius
                canvas.drawCircle(cx, cy, deleteRadius, deleteBgPaint)
                val arm = deleteRadius * 0.42f
                canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, deleteIconPaint)
                canvas.drawLine(cx + arm, cy - arm, cx - arm, cy + arm, deleteIconPaint)
            }

            // 划选中的蓝色框
            if (selecting) {
                selRect.set(
                    minOf(selStartX, selEndX),
                    minOf(selStartY, selEndY),
                    maxOf(selStartX, selEndX),
                    maxOf(selStartY, selEndY)
                )
                canvas.drawRect(selRect, selectionPaint)
                canvas.drawRect(selRect, selectionStroke)
            }

            canvas.restore()
        }

        /** 字号自适应：从大往小试，找到能塞进原文字框的最大字号 */
        private fun fitLayout(text: String, maxWidth: Int, maxHeight: Int, density: Float): StaticLayout? {
            var sp = 21f
            while (sp >= 7f) {
                textPaint.textSize = sp * density
                val layout = StaticLayout.Builder
                    .obtain(text, 0, text.length, textPaint, maxWidth)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setIncludePad(false)
                    .setLineSpacing(0f, 1f)
                    .build()
                if (layout.height <= maxHeight || sp <= 7.5f) return layout
                sp -= 1.5f
            }
            return null
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            // 触摸坐标是窗口内坐标，转成整屏坐标才能和 OCR 的框对齐
            getLocationOnScreen(windowLocation)
            val sx = event.x + windowLocation[0]
            val sy = event.y + windowLocation[1]

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = sx
                    downY = sy
                    selStartX = sx
                    selStartY = sy
                    selEndX = sx
                    selEndY = sy
                    selecting = false
                    handler.postDelayed(longPress, LONG_PRESS_MS)
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (selecting) {
                        selEndX = sx
                        selEndY = sy
                        invalidate()
                    } else if (kotlin.math.abs(sx - downX) > touchSlop ||
                        kotlin.math.abs(sy - downY) > touchSlop
                    ) {
                        // 一动就取消长按，避免滑屏时误触发选区
                        handler.removeCallbacks(longPress)
                    }
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPress)
                    if (selecting) {
                        selecting = false
                        val picked = wordsInSelection()
                        invalidate()
                        if (picked != null) onWordTap(picked)
                        return true
                    }
                    val moved = kotlin.math.abs(sx - downX) > touchSlop ||
                        kotlin.math.abs(sy - downY) > touchSlop
                    if (!moved) handleTap(sx, sy)
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPress)
                    if (selecting) {
                        selecting = false
                        invalidate()
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        /** 收集选区内的词，按阅读顺序拼成词组 */
        private fun wordsInSelection(): OverlayWord? {
            val left = minOf(selStartX, selEndX)
            val right = maxOf(selStartX, selEndX)
            val top = minOf(selStartY, selEndY)
            val bottom = maxOf(selStartY, selEndY)
            if (right - left < 4f || bottom - top < 4f) return null

            data class Hit(val word: OverlayWord, val cx: Float, val cy: Float)

            val hits = mutableListOf<Hit>()
            items.forEach { item ->
                item.words.forEach { word ->
                    val cx = (word.box.left + word.box.right) / 2f
                    val cy = (word.box.top + word.box.bottom) / 2f
                    if (cx in left..right && cy in top..bottom) hits.add(Hit(word, cx, cy))
                }
            }
            if (hits.isEmpty()) return null

            // 同一行内按 x 排序，行与行之间按 y 排序
            hits.sortWith(compareBy({ (it.cy / (10f * density)).toInt() }, { it.cx }))

            val text = hits.joinToString(" ") { it.word.text }
            return OverlayWord(text, Box(left, top, right, bottom))
        }

        private fun handleTap(x: Float, y: Float) {
            // 1. 删除按钮压在块上，优先级最高
            val deleteIndex = items.indexOfFirst { item ->
                rect.set(item.box.left, item.box.top, item.box.right, item.box.bottom)
                rect.inset(-padding, -padding)
                distance(x, y, rect.right - deleteRadius, rect.top + deleteRadius) <= deleteHitRadius
            }
            if (deleteIndex >= 0) {
                items.removeAt(deleteIndex)
                invalidate()
                onItemRemoved()
                return
            }

            // 2. 词
            val word = findWord(x, y)
            if (word != null) {
                onWordTap(word)
                return
            }

            // 3. 空白
            onOutsideTap()
        }

        private fun distance(x1: Float, y1: Float, x2: Float, y2: Float): Float {
            val dx = x1 - x2
            val dy = y1 - y2
            return kotlin.math.sqrt(dx * dx + dy * dy)
        }

        /** 命中最贴近（面积最小）的词 */
        private fun findWord(x: Float, y: Float): OverlayWord? {
            var best: OverlayWord? = null
            var bestArea = Float.MAX_VALUE
            items.forEach { item ->
                item.words.forEach { word ->
                    val tolerant = word.box.inflate(touchSlop, touchSlop * 0.6f)
                    if (tolerant.contains(x, y) && word.box.area < bestArea) {
                        bestArea = word.box.area
                        best = word
                    }
                }
            }
            return best
        }
    }
}
