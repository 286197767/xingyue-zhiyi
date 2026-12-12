package com.xingyue.zhiyi.translate

import com.xingyue.zhiyi.core.ApiConfig
import com.xingyue.zhiyi.core.TranslationProvider

/**
 * 根据配置里的 provider 选一个翻译实现。
 * 上层只依赖 TranslationEngine 接口，换引擎不影响调用方。
 */
object TranslationEngines {

    fun create(configProvider: () -> ApiConfig): TranslationEngine =
        when (configProvider().provider) {
            TranslationProvider.BAIDU -> BaiduTranslateEngine(configProvider)
            TranslationProvider.CUSTOM -> MyApiEngine(configProvider)
        }
}
