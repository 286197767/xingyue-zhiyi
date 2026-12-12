package com.xingyue.zhiyi.translate

import com.xingyue.zhiyi.core.ApiConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 自建批量翻译接口的实现。
 *
 * 配置不再写死在构造参数里，而是通过 configProvider 每次调用时读取，
 * 这样在设置页改完地址立刻生效，不需要重启悬浮球服务。
 *
 * 约定的协议（你的服务端照这个实现即可）：
 *
 *   请求 POST {endpoint}
 *   Headers: Content-Type: application/json
 *            Authorization: Bearer {apiKey}   （apiKey 为空时不发）
 *   {"source":"auto","target":"zh","texts":["Hello","World"]}
 *
 *   响应 200
 *   {"translations":["你好","世界"]}
 *
 * 响应条数必须与请求一致，否则视为失败——静默错位会让译文贴到错误的行上。
 */
class MyApiEngine(
    private val configProvider: () -> ApiConfig,
    private val timeoutMs: Int = 15_000
) : TranslationEngine {

    override val name: String = "自建接口"

    override suspend fun translate(
        texts: List<String>,
        sourceLang: String,
        targetLang: String
    ): List<String> = withContext(Dispatchers.IO) {
        if (texts.isEmpty()) return@withContext emptyList()

        val config = configProvider()

        // 没配地址时不发请求，返回占位文本，让整条链路仍然可见
        if (!config.isConfigured) {
            return@withContext texts.map { "⟨未配置接口⟩$it" }
        }

        val body = JSONObject().apply {
            put("source", sourceLang.ifBlank { config.sourceLang })
            put("target", targetLang.ifBlank { config.targetLang })
            put("texts", JSONArray(texts))
        }.toString()

        val conn = (URL(config.endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            if (config.apiKey.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${config.apiKey}")
            }
        }

        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IOException("接口返回 $code：${err.take(200)}")
            }

            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONObject(raw).getJSONArray("translations")

            if (arr.length() != texts.size) {
                throw IOException("返回条数不匹配：请求 ${texts.size} 条，收到 ${arr.length()} 条")
            }

            List(arr.length()) { i -> arr.getString(i) }
        } finally {
            conn.disconnect()
        }
    }
}
