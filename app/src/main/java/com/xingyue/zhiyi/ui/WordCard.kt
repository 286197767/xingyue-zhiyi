package com.xingyue.zhiyi.ui

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.xingyue.zhiyi.R
import com.xingyue.zhiyi.dict.WordEntry

/**
 * 点击单词后弹出的释义卡片。
 *
 * 用普通 View 而不是 MaterialCardView：覆盖层窗口的 Context 是 Service，
 * 没有 Material 主题，inflate Material 组件会抛异常或丢样式。
 */
class WordCard(
    private val context: Context,
    private val onAddToVocabulary: (WordEntry) -> Unit,
    private val onDismissed: () -> Unit = {}
) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var cardView: View? = null
    private var currentEntry: WordEntry? = null

    val isShowing: Boolean get() = cardView != null

    fun show(entry: WordEntry, anchorX: Float, anchorY: Float, screenWidth: Int, screenHeight: Int) {
        removeCurrent()
        currentEntry = entry

        val view = LayoutInflater.from(context).inflate(R.layout.word_card, null, false)

        view.findViewById<TextView>(R.id.tvWord).text = entry.word

        val phonetic = view.findViewById<TextView>(R.id.tvPhonetic)
        phonetic.text = entry.phonetic
        phonetic.visibility = if (entry.phonetic.isBlank()) View.GONE else View.VISIBLE

        val meaning = view.findViewById<TextView>(R.id.tvMeaning)
        val mainMeaning = entry.primaryMeaning
        meaning.text = if (mainMeaning.isBlank()) {
            context.getString(R.string.card_no_definition)
        } else {
            mainMeaning
        }

        val definitions = view.findViewById<TextView>(R.id.tvDefinitions)
        if (entry.definitions.isEmpty()) {
            definitions.visibility = View.GONE
        } else {
            definitions.visibility = View.VISIBLE
            definitions.text = entry.definitions.joinToString("\n") { d ->
                if (d.partOfSpeech.isBlank()) "· ${d.text}" else "· (${d.partOfSpeech}) ${d.text}"
            }
        }

        view.findViewById<TextView>(R.id.btnAdd).setOnClickListener {
            currentEntry?.let(onAddToVocabulary)
        }
        view.findViewById<TextView>(R.id.btnClose).setOnClickListener { dismiss() }

        // 先测量，否则拿不到高度，位置会算错
        val widthPx = dp(300)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val w = view.measuredWidth
        val h = view.measuredHeight

        val margin = dp(8)
        val gap = dp(20)

        val x = (anchorX - w / 2f)
            .coerceIn(margin.toFloat(), (screenWidth - w - margin).coerceAtLeast(margin).toFloat())
        val y = if (anchorY + gap + h <= screenHeight) {
            anchorY + gap
        } else {
            (anchorY - gap - h).coerceAtLeast(margin.toFloat())
        }

        val params = WindowManager.LayoutParams(
            w,
            h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x.toInt()
            this.y = y.toInt()
        }

        runCatching { windowManager.addView(view, params) }
        cardView = view
    }

    /** 用户主动关闭，会触发 onDismissed */
    fun dismiss() {
        if (cardView == null) return
        removeCurrent()
        onDismissed()
    }

    /** 静默移除，不触发回调（重新 show 时用） */
    private fun removeCurrent() {
        cardView?.let { runCatching { windowManager.removeView(it) } }
        cardView = null
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
