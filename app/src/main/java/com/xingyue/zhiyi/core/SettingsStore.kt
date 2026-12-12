package com.xingyue.zhiyi.core

import android.content.Context

/** 翻译服务的提供方。直连百度，或者你自己的中转接口 */
enum class TranslationProvider {
    BAIDU,
    CUSTOM;

    companion object {
        fun fromName(name: String?): TranslationProvider =
            entries.firstOrNull { it.name == name } ?: BAIDU
    }
}

/** 译文怎么呈现：盖在原文上，还是收到一个独立悬浮窗里 */
enum class DisplayMode {
    /** 直接覆盖原文位置 */
    OVERLAY,

    /** 汇总到一个可拖动的悬浮窗面板 */
    PANEL;

    companion object {
        fun fromName(name: String?): DisplayMode =
            entries.firstOrNull { it.name == name } ?: OVERLAY
    }
}

/** 一次翻译所需的全部外部配置 */
data class ApiConfig(
    val provider: TranslationProvider = TranslationProvider.BAIDU,

    /** 百度翻译开放平台的 APP ID */
    val appId: String = "",
    /** 百度翻译开放平台的密钥（不是 APP ID，别填反） */
    val secretKey: String = "",

    /** 自定义中转接口地址 */
    val endpoint: String = "",
    /** 自定义中转接口的 Key */
    val apiKey: String = "",

    val sourceLang: String = "auto",
    val targetLang: String = "zh"
) {
    val isConfigured: Boolean
        get() = when (provider) {
            TranslationProvider.BAIDU -> appId.isNotBlank() && secretKey.isNotBlank()
            TranslationProvider.CUSTOM -> endpoint.isNotBlank()
        }
}

/** 外观偏好。与翻译配置分开存，改外观不必碰密钥 */
data class AppearanceConfig(
    val displayMode: DisplayMode = DisplayMode.OVERLAY,
    /** 悬浮球不透明度 0-255 */
    val ballAlpha: Int = 224,
    /** 悬浮窗 / 覆盖层背景不透明度 0-255 */
    val panelAlpha: Int = 230,
    /** 悬浮球直径，单位 dp */
    val ballSizeDp: Int = 52
)

/**
 * 配置的持久化。用 SharedPreferences 而不是 DataStore，是因为这里只有几个键值，
 * 同步读取更简单——翻译流程每次都要读，不想为了读配置引入协程等待。
 *
 * 注意：密钥是明文存在应用私有目录里的。自用足够，但如果要发布，
 * 应当改成「只存服务端下发的短期 token」，不要存长期密钥。
 */
class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): ApiConfig = ApiConfig(
        provider = TranslationProvider.fromName(prefs.getString(KEY_PROVIDER, null)),
        appId = prefs.getString(KEY_APP_ID, "").orEmpty(),
        secretKey = prefs.getString(KEY_SECRET_KEY, "").orEmpty(),
        endpoint = prefs.getString(KEY_ENDPOINT, "").orEmpty(),
        apiKey = prefs.getString(KEY_API_KEY, "").orEmpty(),
        sourceLang = prefs.getString(KEY_SOURCE_LANG, "auto").orEmpty(),
        targetLang = prefs.getString(KEY_TARGET_LANG, "zh").orEmpty()
    )

    fun save(config: ApiConfig) {
        prefs.edit()
            .putString(KEY_PROVIDER, config.provider.name)
            .putString(KEY_APP_ID, config.appId.trim())
            .putString(KEY_SECRET_KEY, config.secretKey.trim())
            .putString(KEY_ENDPOINT, config.endpoint.trim())
            .putString(KEY_API_KEY, config.apiKey.trim())
            .putString(KEY_SOURCE_LANG, config.sourceLang.trim().ifBlank { "auto" })
            .putString(KEY_TARGET_LANG, config.targetLang.trim().ifBlank { "zh" })
            .apply()
    }

    fun loadAppearance(): AppearanceConfig = AppearanceConfig(
        displayMode = DisplayMode.fromName(prefs.getString(KEY_DISPLAY_MODE, null)),
        ballAlpha = prefs.getInt(KEY_BALL_ALPHA, 224).coerceIn(0, 255),
        panelAlpha = prefs.getInt(KEY_PANEL_ALPHA, 230).coerceIn(0, 255),
        ballSizeDp = prefs.getInt(KEY_BALL_SIZE, 52).coerceIn(40, 72)
    )

    fun saveAppearance(config: AppearanceConfig) {
        prefs.edit()
            .putString(KEY_DISPLAY_MODE, config.displayMode.name)
            .putInt(KEY_BALL_ALPHA, config.ballAlpha.coerceIn(0, 255))
            .putInt(KEY_PANEL_ALPHA, config.panelAlpha.coerceIn(0, 255))
            .putInt(KEY_BALL_SIZE, config.ballSizeDp.coerceIn(40, 72))
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "xingyue_settings"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_APP_ID = "baidu_app_id"
        private const val KEY_SECRET_KEY = "baidu_secret_key"
        private const val KEY_ENDPOINT = "api_endpoint"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_SOURCE_LANG = "source_lang"
        private const val KEY_TARGET_LANG = "target_lang"

        private const val KEY_DISPLAY_MODE = "display_mode"
        private const val KEY_BALL_ALPHA = "ball_alpha"
        private const val KEY_PANEL_ALPHA = "panel_alpha"
        private const val KEY_BALL_SIZE = "ball_size"
    }
}
