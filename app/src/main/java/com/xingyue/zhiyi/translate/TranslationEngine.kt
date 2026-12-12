package com.xingyue.zhiyi.translate

/**
 * 翻译层的唯一入口。换引擎（自建服务 / 有道 / DeepL / 本地模型）只改实现，上层不动。
 *
 * 约定：一次调用翻译多段文字（批量），不要在外层循环里逐条调用——
 * 一屏可能有二十几行，逐条发就是二十几次网络往返。
 */
interface TranslationEngine {
    val name: String

    /**
     * @param texts 待翻译的多段文字，顺序与返回结果严格一一对应
     * @param sourceLang 源语言代码，如 "auto" / "en" / "ja"
     * @param targetLang 目标语言代码，如 "zh"
     */
    suspend fun translate(
        texts: List<String>,
        sourceLang: String = "auto",
        targetLang: String = "zh"
    ): List<String>
}
