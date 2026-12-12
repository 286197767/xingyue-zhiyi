package com.xingyue.zhiyi.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.ActionMode
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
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
            val tvTarget = row.findViewById<TextView>(R.id.tvTarget)
            tvTarget.text = entry.translated

            /*
             * 译文设为可选，长按就能选词，选中的片段可以是单词也可以是词组。
             * 系统的「全选/复制」菜单被替换成「查词/复制/朗读」，
             * 拖手柄扩展选区仍然可用，所以选词组是自然支持的。
             */
            tvTarget.customSelectionActionModeCallback = object : ActionMode.Callback {
                override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                    menu.clear()
                    menu.add(0, ACTION_LOOKUP, 0, context.getString(R.string.selection_lookup))
                    menu.add(0, ACTION_COPY, 1, context.getString(R.string.selection_copy))
                    menu.add(0, ACTION_SPEAK, 2, context.getString(R.string.selection_speak))
                    return true
                }

                override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

                override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                    val picked = selectedText(tvTarget) ?: return true
                    when (item.itemId) {
                        ACTION_LOOKUP -> onLookup(picked)
                        ACTION_COPY -> onCopyText(picked)
                        ACTION_SPEAK -> onSpeakText(picked)
                    }
                    mode.finish()
                    return true
                }

                override fun onDestroyActionMode(mode: ActionMode) = Unit
            }

            // 点条目空白处仍然是复制整条，不影响选词
            row.setOnClickListener { onCopy(entry) }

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

    /** 取出当前选中的文本，用于查词/复制/朗读 */
    private fun selectedText(view: TextView): String? {
        val start = view.selectionStart
        val end = view.selectionEnd
        if (start < 0 || end < 0) return null
        val from = minOf(start, end)
        val to = maxOf(start, end)
        if (to <= from) return null
        return view.text.subSequence(from, to).toString().trim().ifBlank { null }
    }

    companion object {
        private const val ACTION_LOOKUP = 1
        private const val ACTION_COPY = 2
        private const val ACTION_SPEAK = 3
    }
}
