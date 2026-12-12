package com.xingyue.zhiyi.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.xingyue.zhiyi.R

/**
 * 悬浮窗模式：把译文收进一个可拖动的卡片面板，不遮挡原文。
 *
 * 与覆盖层互斥——用户按设置里的 displayMode 二选一。
 * 每条译文可以单独删除（× ），清空或删到没有时会自动关闭并回调 onEmpty。
 */
class TranslationPanel(
    private val context: Context,
    private val panelAlpha: Int = 235,
    private val onAllCleared: () -> Unit = {},
    /** 点击条目：复制整条译文 */
    private val onCopy: (Entry) -> Unit = {},
    /** 选中文本后点「查词」 */
    private val onLookup: (String) -> Unit = {},
    /** 选中文本后点「复制」 */
    private val onCopyText: (String) -> Unit = {},
    /** 选中文本后点「朗读」 */
    private val onSpeakText: (String) -> Unit = {}
) {

    data class Entry(val source: String, val translated: String)

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val density = context.resources.displayMetrics.density

    private var panelView: View? = null
    private var params: WindowManager.LayoutParams? = null
    private val entries = mutableListOf<Entry>()

    private var dragStartX = 0
    private var dragStartY = 0
    private var downRawX = 0f
    private var downRawY = 0f

    val isShowing: Boolean get() = panelView != null

    fun show(newEntries: List<Entry>) {
        entries.clear()
        entries.addAll(newEntries)
        if (entries.isEmpty()) {
            hide()
            return
        }

        val view = panelView ?: createView()
        renderEntries(view)
        limitHeightIfNeeded(view)
    }

    fun hide() {
        panelView?.let { runCatching { windowManager.removeView(it) } }
        panelView = null
        params = null
        entries.clear()
    }

    private fun createView(): View {
        val view = LayoutInflater.from(context).inflate(R.layout.translation_panel, null, false)

        val bg = GradientDrawable().apply {
            cornerRadius = 18f * density
            setColor(Color.argb(panelAlpha.coerceIn(0, 255), 0x1A, 0x1D, 0x24))
        }
        view.background = bg

        val metrics = context.resources.displayMetrics
        val widthPx = (300 * density).toInt()

        val lp = WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (metrics.widthPixels - widthPx - (12 * density).toInt()).coerceAtLeast(0)
            y = metrics.heightPixels / 5
        }
        params = lp

        // 拖标题栏移动整个面板
        val header = view.findViewById<View>(R.id.header)
        header.setOnTouchListener { _, event ->
            val lpCurrent = params ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartX = lpCurrent.x
                    dragStartY = lpCurrent.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    lpCurrent.x = dragStartX + (event.rawX - downRawX).toInt()
                    lpCurrent.y = dragStartY + (event.rawY - downRawY).toInt()
                    runCatching { windowManager.updateViewLayout(view, lpCurrent) }
                    true
                }

                else -> false
            }
        }

        view.findViewById<TextView>(R.id.btnClose).setOnClickListener { hide() }

        view.findViewById<TextView>(R.id.btnClear).setOnClickListener {
            entries.clear()
            hide()
            onAllCleared()
        }

        runCatching { windowManager.addView(view, lp) }
        panelView = view
        return view
    }

    private fun renderEntries(view: View) {
        val container = view.findViewById<LinearLayout>(R.id.container)
        container.removeAllViews()

        val inflater = LayoutInflater.from(context)
        entries.forEachIndexed { index, entry ->
            val row = inflater.inflate(R.layout.item_translation_entry, container, false)
            row.findViewById<TextView>(R.id.tvSource).text = entry.source
            // 原文也要能点：用户真正想查的是原文里的英文，译文已经是中文了
            val tvSource = row.findViewById<TextView>(R.id.tvSource)
            tvSource.text = linkifyWords(entry.source)
            tvSource.movementMethod = LinkMovementMethod.getInstance()

            val tvTarget = row.findViewById<TextView>(R.id.tvTarget)
            tvTarget.text = linkifyWords(entry.translated)
            tvTarget.movementMethod = LinkMovementMethod.getInstance()

            // 点条目空白处复制整条
            row.setOnClickListener { onCopy(entry) }
            // 长按查原文整句：译文已是目标语言，再查没有意义
            row.setOnLongClickListener {
                onLookup(entry.source.ifBlank { entry.translated })
                true
            }

            row.findViewById<TextView>(R.id.btnDelete).setOnClickListener {
                if (index in entries.indices) {
                    entries.removeAt(index)
                    if (entries.isEmpty()) {
                        hide()
                        onAllCleared()
                    } else {
                        panelView?.let { renderEntries(it) }
                        limitHeightIfNeeded(panelView!!)
                    }
                }
            }

            container.addView(row)
        }

        view.findViewById<TextView>(R.id.tvCount).text =
            context.getString(R.string.panel_count, entries.size)
    }

    /** 条目太多时把滚动区限制在屏幕一半高度，避免面板顶到状态栏外 */
    @SuppressLint("ClickableViewAccessibility")
    private fun limitHeightIfNeeded(view: View) {
        view.post {
            val metrics = context.resources.displayMetrics
            val maxHeight = (metrics.heightPixels * 0.55f).toInt()
            if (view.height > maxHeight) {
                val header = view.findViewById<View>(R.id.header)
                val scroll = view.findViewById<ScrollView>(R.id.scroll)
                val available = (maxHeight - header.height).coerceAtLeast((120 * density).toInt())
                scroll.layoutParams = scroll.layoutParams.apply { height = available }
                scroll.requestLayout()
            }
        }
    }

    /**
     * 把译文里的英文单词变成可点击区域。
     * 不依赖窗口焦点，所以在悬浮窗里也能用。
     */
    private fun linkifyWords(text: String): CharSequence {
        val spannable = SpannableString(text)
        WORD_REGEX.findAll(text).forEach { match ->
            val word = match.value
            spannable.setSpan(
                object : ClickableSpan() {
                    override fun onClick(widget: View) {
                        onLookup(word)
                    }

                    // 不加下划线，保持译文干净；靠点击反馈区分
                    override fun updateDrawState(ds: TextPaint) {
                        ds.color = Color.WHITE
                        ds.isUnderlineText = false
                    }
                },
                match.range.first,
                match.range.last + 1,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return spannable
    }

    companion object {
        /** 英文单词（含连字符和撇号），中文不切分 */
        private val WORD_REGEX = Regex("[A-Za-z][A-Za-z'\\-]*")
    }
}
