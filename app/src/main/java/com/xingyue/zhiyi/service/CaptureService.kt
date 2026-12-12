package com.xingyue.zhiyi.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.xingyue.zhiyi.App
import com.xingyue.zhiyi.MainActivity
import com.xingyue.zhiyi.R
import com.xingyue.zhiyi.capture.ScreenCapturer
import com.xingyue.zhiyi.core.ApiConfig
import com.xingyue.zhiyi.core.AppearanceConfig
import com.xingyue.zhiyi.core.Box
import com.xingyue.zhiyi.core.CoordinateMapper
import com.xingyue.zhiyi.core.DisplayMode
import com.xingyue.zhiyi.core.TranslationCache
import com.xingyue.zhiyi.data.QueryKind
import com.xingyue.zhiyi.data.RecordRepository
import com.xingyue.zhiyi.dict.DictionaryEngine
import com.xingyue.zhiyi.dict.WordEntry
import com.xingyue.zhiyi.ocr.MlKitOcrEngine
import com.xingyue.zhiyi.ocr.OcrLine
import com.xingyue.zhiyi.ocr.OcrWord
import com.xingyue.zhiyi.translate.TranslationEngines
import com.xingyue.zhiyi.ui.FloatingBall
import com.xingyue.zhiyi.ui.RegionSelector
import com.xingyue.zhiyi.ui.TranslationBar
import com.xingyue.zhiyi.ui.TranslationOverlay
import com.xingyue.zhiyi.ui.TranslationPanel
import com.xingyue.zhiyi.ui.WordCard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 前台服务：持有 MediaProjection、悬浮球、框选层、覆盖层和单词卡片。
 *
 * 交互：
 *  - 单击悬浮球 → 全屏取词翻译；译文已显示时再点 → 关闭
 *  - 长按悬浮球 → 进入框选模式，拖出矩形后只翻译该区域
 *  - 点译文里的词 → 查词典弹卡片
 *  - 点译文空白处 → 关闭译文
 *
 * 为什么必须是前台服务：Android 14+ 规定 mediaProjection 类型只能在带前台通知的服务里用，
 * 且每次投屏会话都要用户重新授权（session 不可复用）。
 */
class CaptureService : Service() {

    companion object {
        private const val TAG = "CaptureService"
        private const val CHANNEL_ID = "xingyue_capture"
        private const val NOTIFICATION_ID = 1001

        /** 隐藏窗口后等一小会儿，确保它从合成层消失再截图（90ms 实测不够，给到 250ms） */
        private const val WINDOW_HIDE_DELAY_MS = 250L

        const val ACTION_START = "com.xingyue.zhiyi.action.START"
        const val ACTION_STOP = "com.xingyue.zhiyi.action.STOP"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private val _state = MutableStateFlow<ServiceState>(ServiceState.Idle)
        val state: StateFlow<ServiceState> = _state.asStateFlow()

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, CaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, CaptureService::class.java).apply { action = ACTION_STOP }
            )
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var floatingBall: FloatingBall
    private lateinit var overlay: TranslationOverlay
    private lateinit var regionSelector: RegionSelector
    private lateinit var wordCard: WordCard
    private lateinit var panel: TranslationPanel
    private lateinit var bar: TranslationBar

    private var appearance = AppearanceConfig()

    private var projection: MediaProjection? = null
    private var busy = false

    /** 复用同一个 VirtualDisplay：Android 14 起 MediaProjection token 只能建一次显示 */
    private var capturer: ScreenCapturer? = null

    /** 最近一次显示的译文，卡片关闭后用它恢复 */
    private var lastItems: List<TranslationOverlay.OverlayItem> = emptyList()

    private val ocrEngine = MlKitOcrEngine()

    // 每次调用都从设置里读最新配置，改完设置无需重启服务
    private val configProvider: () -> ApiConfig = { (application as App).settings.load() }

    private val dictionary by lazy { DictionaryEngine(configProvider) }
    private val repository by lazy { RecordRepository(this) }
    private val cache = TranslationCache()

    /** 朗读用。初始化是异步的，第一次可能还没就绪，失败就算了 */
    private var tts: TextToSpeech? = null

    override fun onCreate() {
        super.onCreate()
        tts = runCatching {
            TextToSpeech(this) { /* 初始化完成回调，不阻塞主流程 */ }
        }.getOrNull()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            else -> Unit
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun handleStart(intent: Intent) {
        createChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val resultData = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (projection == null && resultData != null) {
            initProjection(resultCode, resultData)
        }

        ensureOverlays()
        _state.value = ServiceState.Idle
    }

    /** 必须先 registerCallback，再 createVirtualDisplay；顺序错了 Android 14+ 直接抛异常 */
    private fun initProjection(resultCode: Int, data: Intent) {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val created = manager.getMediaProjection(resultCode, data) ?: return
        created.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                projection = null
                runCatching { capturer?.release() }
                capturer = null
                if (this@CaptureService::overlay.isInitialized) overlay.hide()
                _state.value = ServiceState.Error("屏幕录制授权被系统或用户终止")
            }
        }, Handler(Looper.getMainLooper()))
        projection = created
    }

    private fun ensureOverlays() {
        if (this::floatingBall.isInitialized && floatingBall.isShowing) return

        appearance = (application as App).settings.loadAppearance()

        floatingBall = FloatingBall(
            context = this,
            onTap = { onBallTapped() },
            onLongPress = { onBallLongPressed() },
            alpha = appearance.ballAlpha,
            sizeDp = appearance.ballSizeDp
        )

        overlay = TranslationOverlay(
            context = this,
            panelAlpha = appearance.panelAlpha,
            onWordTap = { word -> lookupWord(word) },
            onOutsideTap = { hideAllTranslations() }
        )

        panel = TranslationPanel(
            context = this,
            panelAlpha = appearance.panelAlpha,
            onAllCleared = { _state.value = ServiceState.Idle },
            onCopy = { entry -> copyText(entry.translated) },
            onLookup = { text -> lookupText(text) },
            onCopyText = { text -> copyText(text) },
            onSpeakText = { text -> speak(text) }
        )

        bar = TranslationBar(
            context = this,
            panelAlpha = appearance.panelAlpha,
            onSpeak = { speak(lastTranslatedText()) },
            onCopy = { copyText(lastTranslatedText()) },
            onClose = { hideAllTranslations() }
        )

        regionSelector = RegionSelector(
            context = this,
            onSelected = { screenBox -> startCapture(screenBox) },
            onCancelled = { _state.value = ServiceState.Idle }
        )

        wordCard = WordCard(
            context = this,
            onAddToVocabulary = { entry -> addToVocabulary(entry) },
            onDismissed = {
                // 从面板查词时面板仍开着，不要重复铺一遍译文
                if (!(this::panel.isInitialized && panel.isShowing)) restoreOverlay()
            }
        )

        runCatching { floatingBall.show() }
            .onFailure { _state.value = ServiceState.Error("悬浮窗创建失败：${it.message}") }
    }

    /** 单击悬浮球 = 框选区域（仿 Screen Translate 的默认行为） */
    private fun onBallTapped() {
        if (overlay.isShowing || panel.isShowing) {
            hideAllTranslations()
            return
        }
        if (busy) return
        runCatching { regionSelector.show() }
            .onFailure { _state.value = ServiceState.Error("框选层创建失败：${it.message}") }
    }

    /** 长按悬浮球 = 全屏翻译 */
    private fun onBallLongPressed() {
        if (overlay.isShowing || panel.isShowing) {
            hideAllTranslations()
            return
        }
        if (busy) return
        wordCard.takeIf { this::wordCard.isInitialized }?.dismiss()
        startCapture(region = null)
    }

    /** 收起所有译文相关浮层 */
    private fun hideAllTranslations() {
        if (this::bar.isInitialized) bar.hide()
        if (this::overlay.isInitialized) overlay.hide()
        if (this::panel.isInitialized) panel.hide()
        _state.value = ServiceState.Idle
    }

    /** 操作条上「朗读/复制」用的整段译文 */
    private fun lastTranslatedText(): String =
        lastItems.joinToString("\n") { it.translated }

    /** region 为 null 表示整屏翻译 */
    private fun startCapture(region: Box?) {
        if (busy) return
        busy = true

        scope.launch {
            try {
                runPipeline(region)
            } catch (e: Exception) {
                _state.value = ServiceState.Error(e.message ?: e.javaClass.simpleName)
            } finally {
                busy = false
            }
        }
    }

    private suspend fun runPipeline(region: Box?) {
        val activeProjection = projection
            ?: throw IllegalStateException("还没有屏幕录制授权，请回主界面重新启动")

        // 关键：截图前先藏掉自己的译文窗口。
        // 否则上一次的译文会被一起截进画面，OCR 再把「原文+旧译文」当成新内容翻一遍，
        // 结果就是一层层叠上去。等一小会儿是为了让窗口真正从合成层消失。
        if (this::overlay.isInitialized) overlay.hide()
        if (this::panel.isInitialized) panel.hide()
        if (this::bar.isInitialized) bar.hide()
        delay(WINDOW_HIDE_DELAY_MS)

        val metrics = realMetrics()

        _state.value = ServiceState.Capturing
        val activeCapturer = capturer ?: ScreenCapturer(
            projection = activeProjection,
            width = metrics.widthPixels,
            height = metrics.heightPixels,
            densityDpi = metrics.densityDpi
        ).also { capturer = it }

        val full = activeCapturer.capture()
        Log.d(TAG, "captured ${full.width}x${full.height}, region=$region")

        val mapper = CoordinateMapper(
            screenWidth = metrics.widthPixels,
            screenHeight = metrics.heightPixels,
            bitmapWidth = full.width,
            bitmapHeight = full.height
        )

        // 框选时先裁切，只对选区内做 OCR；记下裁切原点，稍后把坐标还原回去
        val target: Bitmap
        var originX = 0f
        var originY = 0f

        if (region != null) {
            val raw = mapper.unmap(region).clampTo(full.width.toFloat(), full.height.toFloat())
            val left = raw.left.toInt().coerceIn(0, (full.width - 1).coerceAtLeast(0))
            val top = raw.top.toInt().coerceIn(0, (full.height - 1).coerceAtLeast(0))
            val width = raw.width.toInt().coerceIn(1, (full.width - left).coerceAtLeast(1))
            val height = raw.height.toInt().coerceIn(1, (full.height - top).coerceAtLeast(1))
            target = Bitmap.createBitmap(full, left, top, width, height)
            originX = left.toFloat()
            originY = top.toFloat()
        } else {
            target = full
        }

        _state.value = ServiceState.Recognizing
        val rawLines = ocrEngine.recognize(target)
        Log.d(TAG, "crop ${target.width}x${target.height} origin=($originX,$originY) lines=${rawLines.size}")
        if (rawLines.isEmpty()) {
            _state.value = ServiceState.NoText
            return
        }

        // 裁切图坐标 → 原图坐标
        val lines: List<OcrLine> = if (originX == 0f && originY == 0f) {
            rawLines
        } else {
            rawLines.map { line ->
                OcrLine(
                    text = line.text,
                    box = line.box.offset(originX, originY),
                    words = line.words.map { w: OcrWord ->
                        OcrWord(w.text, w.box.offset(originX, originY))
                    }
                )
            }
        }

        _state.value = ServiceState.Translating
        val translated = translateWithCache(lines.map { it.text })

        val items = lines.mapIndexed { index, line ->
            TranslationOverlay.OverlayItem(
                box = mapper.map(line.box),
                translated = translated[index],
                source = line.text,
                words = line.words.map { w ->
                    TranslationOverlay.OverlayWord(w.text, mapper.map(w.box))
                }
            )
        }

        lastItems = items
        showResult(items)

        // 记一条历史；整屏可能几十行，截断到 1000 字符避免记录过大
        repository.addHistory(
            source = lines.joinToString("\n") { it.text }.take(1000),
            translated = translated.joinToString("\n").take(1000),
            kind = if (region == null) QueryKind.FULL_SCREEN else QueryKind.REGION
        )
        _state.value = ServiceState.Done(
            lines.mapIndexed { i, l -> "${l.text}  →  ${translated[i]}" }.joinToString("\n")
        )
    }

    /** 按设置里的显示方式呈现：覆盖原文，或收进悬浮窗面板 */
    private fun showResult(items: List<TranslationOverlay.OverlayItem>) {
        if (items.isEmpty()) return
        if (appearance.displayMode == DisplayMode.PANEL) {
            panel.show(items.map { TranslationPanel.Entry(it.source, it.translated) })
        } else {
            overlay.show(items)
        }
        if (this::bar.isInitialized) bar.show()
    }

    /** 在悬浮窗面板里选中词/词组后查义：面板保持打开，卡片盖在上面 */
    private fun lookupText(text: String) {
        scope.launch {
            _state.value = ServiceState.LookingUp(text)
            val entry = runCatching { dictionary.lookup(text) }.getOrNull()
            if (entry == null || entry.isEmpty) {
                _state.value = ServiceState.Error("没有查到「$text」")
                return@launch
            }
            _state.value = ServiceState.Done(entry.primaryMeaning)
            repository.addHistory(entry.word, entry.primaryMeaning, QueryKind.WORD)

            val metrics = realMetrics()
            wordCard.show(
                entry = entry,
                anchorX = metrics.widthPixels / 2f,
                anchorY = metrics.heightPixels * 0.42f,
                screenWidth = metrics.widthPixels,
                screenHeight = metrics.heightPixels
            )
        }
    }

    /** 点词查义：先收起译文，弹卡片，关闭卡片后再把译文放回来 */
    private fun lookupWord(word: TranslationOverlay.OverlayWord) {
        overlay.hide()
        if (this::panel.isInitialized) panel.hide()
        scope.launch {
            _state.value = ServiceState.LookingUp(word.text)
            val entry = runCatching { dictionary.lookup(word.text) }.getOrNull()
            if (entry == null || entry.isEmpty) {
                _state.value = ServiceState.Error("没有查到「${word.text}」")
                restoreOverlay()
                return@launch
            }
            _state.value = ServiceState.Done(entry.primaryMeaning)
            repository.addHistory(entry.word, entry.primaryMeaning, QueryKind.WORD)
            val metrics = realMetrics()
            wordCard.show(
                entry = entry,
                anchorX = word.box.centerX,
                anchorY = word.box.centerY,
                screenWidth = metrics.widthPixels,
                screenHeight = metrics.heightPixels
            )
        }
    }

    private fun copyText(text: String) {
        runCatching {
            val manager = getSystemService(ClipboardManager::class.java)
            manager.setPrimaryClip(ClipData.newPlainText("xingyue", text))
        }
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun speak(text: String) {
        val engine = tts ?: return
        runCatching {
            engine.language = java.util.Locale.CHINESE
            engine.speak(
                text,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "xingyue-${System.currentTimeMillis()}"
            )
        }
    }

    private fun addToVocabulary(entry: WordEntry) {
        scope.launch {
            val added = repository.addWord(entry)
            Toast.makeText(
                this@CaptureService,
                if (added) R.string.card_added else R.string.word_already_exists,
                Toast.LENGTH_SHORT
            ).show()
            wordCard.dismiss()
        }
    }

    private fun restoreOverlay() {
        if (lastItems.isNotEmpty()) showResult(lastItems)
    }

    /** 先查缓存，只把没命中的批量发出去——一屏重复文案很多，这一层能省掉大量请求 */
    private suspend fun translateWithCache(texts: List<String>): List<String> {
        val config = (application as App).settings.load()
        val from = config.sourceLang
        val to = config.targetLang
        val result = arrayOfNulls<String>(texts.size)
        val missing = mutableListOf<Pair<Int, String>>()

        texts.forEachIndexed { index, text ->
            val hit = cache.get(text, from, to)
            if (hit != null) result[index] = hit else missing.add(index to text)
        }

        if (missing.isNotEmpty()) {
            val fresh = TranslationEngines.create(configProvider)
                .translate(missing.map { it.second }, from, to)
            missing.forEachIndexed { i, (originalIndex, original) ->
                result[originalIndex] = fresh[i]
                cache.put(original, from, to, fresh[i])
            }
        }

        return result.map { it.orEmpty() }
    }

    @Suppress("DEPRECATION")
    private fun realMetrics(): DisplayMetrics {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        return DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply { setShowBadge(false) }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .setContentTitle(getString(R.string.notif_title))
        .setContentText(getString(R.string.notif_text))
        .setSmallIcon(android.R.drawable.ic_menu_search)
        .setOngoing(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        .build()

    override fun onDestroy() {
        scope.cancel()
        if (this::wordCard.isInitialized) runCatching { wordCard.dismiss() }
        if (this::bar.isInitialized) bar.hide()
        if (this::panel.isInitialized) panel.hide()
        if (this::regionSelector.isInitialized) regionSelector.hide()
        if (this::overlay.isInitialized) overlay.hide()
        if (this::floatingBall.isInitialized) floatingBall.hide()
        runCatching { capturer?.release() }
        capturer = null
        runCatching { tts?.shutdown() }
        tts = null
        projection?.stop()
        projection = null
        runCatching { ocrEngine.close() }
        _state.value = ServiceState.Idle
        super.onDestroy()
    }
}
