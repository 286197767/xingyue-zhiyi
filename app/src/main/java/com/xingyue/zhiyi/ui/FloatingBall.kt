package com.xingyue.zhiyi.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs

/**
 * 可拖动的悬浮球。
 *  - 单击：取词翻译
 *  - 长按：进入框选模式
 *  - 拖动：只移动位置
 *
 * 视觉是「玻璃拟态」：径向渐变底 + 高光描边 + 矢量双向箭头图标，
 * 整体不透明度由设置里的 alpha 控制。
 */
class FloatingBall(
    private val context: Context,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit = {},
    private val alpha: Int = 224,
    private val sizeDp: Int = 52
) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val handler = Handler(Looper.getMainLooper())

    private var ballView: View? = null
    private lateinit var params: WindowManager.LayoutParams

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false
    private var longPressFired = false

    val isShowing: Boolean get() = ballView != null

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (ballView != null) return

        val size = dp(sizeDp)
        val metrics = context.resources.displayMetrics

        params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = metrics.widthPixels - size - dp(16)
            y = metrics.heightPixels / 3
        }

        val view = BallView(context, size, alpha)

        val longPressAction = Runnable {
            if (!dragging) {
                longPressFired = true
                onLongPress()
            }
        }

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    longPressFired = false
                    handler.postDelayed(longPressAction, LONG_PRESS_MS)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                        // 一旦开始拖动就取消长按，避免拖到一半弹出框选
                        handler.removeCallbacks(longPressAction)
                    }
                    if (dragging) {
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        windowManager.updateViewLayout(view, params)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPressAction)
                    if (!dragging && !longPressFired) onTap()
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressAction)
                    true
                }

                else -> false
            }
        }

        windowManager.addView(view, params)
        ballView = view
    }

    fun hide() {
        handler.removeCallbacksAndMessages(null)
        ballView?.let {
            runCatching { windowManager.removeView(it) }
        }
        ballView = null
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    /**
     * 玻璃球：径向渐变（左上偏亮）做底，外圈一道细高光，中间画双向箭头。
     * 不用 elevation 是因为 WindowManager 里它不生效。
     */
    private class BallView(
        context: Context,
        private val diameter: Int,
        alphaValue: Int
    ) : View(context) {

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E6202124")
        }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = diameter * 0.058f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val iconPath = android.graphics.Path()

        init {
            this.alpha = (alphaValue / 255f).coerceIn(0.2f, 1f)
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val radius = minOf(width, height) / 2f - diameter * 0.03f

            canvas.drawCircle(cx, cy, radius, fillPaint)

            /*
             * 四角取景框：四个 L 形角标，表示「框住屏幕上的文字」。
             * 和「单击悬浮球 = 框选」的操作语义一致，也不跟 APP 图标里的月牙重复。
             */
            val half = radius * 0.46f
            val arm = half * 0.62f
            val left = cx - half
            val right = cx + half
            val top = cy - half
            val bottom = cy + half

            iconPath.reset()

            // 左上
            iconPath.moveTo(left, top + arm)
            iconPath.lineTo(left, top)
            iconPath.lineTo(left + arm, top)
            // 右上
            iconPath.moveTo(right - arm, top)
            iconPath.lineTo(right, top)
            iconPath.lineTo(right, top + arm)
            // 右下
            iconPath.moveTo(right, bottom - arm)
            iconPath.lineTo(right, bottom)
            iconPath.lineTo(right - arm, bottom)
            // 左下
            iconPath.moveTo(left + arm, bottom)
            iconPath.lineTo(left, bottom)
            iconPath.lineTo(left, bottom - arm)

            canvas.drawPath(iconPath, iconPaint)
        }
    }

    companion object {
        private const val LONG_PRESS_MS = 450L
    }
}
