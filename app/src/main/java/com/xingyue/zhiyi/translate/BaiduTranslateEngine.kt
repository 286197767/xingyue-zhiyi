package com.xingyue.zhiyi.translate

import android.os.SystemClock
import android.util.Log
import com.xingyue.zhiyi.core.ApiConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * 百度翻译开放平台（通用文本翻译）。
 *
 * 这个接口有几个必须绕开的特性，都在下面处理了：
 *
 * 1. **没有数组批量**。一次只能翻一段 q。所以把多段用换行拼成一个 q 提交，
 *    百度会按行返回 trans_result。但译文有可能改变换行数量，导致行数对不上，
 *    这时必须回退成逐条请求——否则译文会错位贴到别的行上。
 * 2. **单次长度有限**。未认证 1000 字符，个人认证后 6000。这里按 4000 保守分批。
 * 3. **签名是 MD5(appid + q + salt + 密钥)**，小写十六进制。
 * 4. **语言代码不是标准 ISO**：日文是 jp 不是 ja，韩文是 kor 不是 ko，法文是 fra。
 */
class BaiduTranslateEngine(
    private val configProvider: () -> ApiConfig,
    private val timeoutMs: Int = 15_000
) : TranslationEngine {

    override val name: String = "百度翻译"

    /** 上次请求的时间，用来做节流 */
    private var lastRequestAt = 0L

    /**
     * 动态请求间隔。个人实名认证后 QPS = 10，110ms 就够；
     * 若撞到 54003（未认证 QPS=1），自动翻倍退避，不用手工改配置。
     */
    private var intervalMs = BASE_INTERVAL_MS

    override suspend fun translate(
        texts: List<String>,
        sourceLang: String,
        targetLang: String
    ): List<String> = withContext(Dispatchers.IO) {
        if (texts.isEmpty()) return@withContext emptyList()

        val config = configProvider()
        if (config.appId.isBlank() || config.secretKey.isBlank()) {
            return@withContext texts.map { "⟨未配置百度 APP ID / 密钥⟩$it" }
        }

        val from = mapLanguage(sourceLang.ifBlank { config.sourceLang })
        val to = mapLanguage(targetLang.ifBlank { config.targetLang })

        // 段落内部的换行会打乱「按行对应」的关系，先压平成空格
        val flattened = texts.map { it.replace('\n', ' ') }
        val result = arrayOfNulls<String>(flattened.size)

        var start = 0
        while (start < flattened.size) {
            var end = start
            var length = 0
            while (end < flattened.size && length + flattened[end].length + 1 <= MAX_QUERY_CHARS) {
                length += flattened[end].length + 1
                end++
            }
            // 单段本身就超长时也必须前进一格，否则死循环
            if (end == start) end = start + 1

            val slice = flattened.subList(start, end)
            val batch = request(slice.joinToString("\n"), from, to, config)

            when {
                // 常态：百度按行返回，一条对应一行
                batch.size == slice.size -> {
                    batch.forEachIndexed { offset, text -> result[start + offset] = text }
                }

                // 源语言与目标语言相同时，百度会把整段合并成一条，译文里用 \n 分行。
                // 这种情况拆开就能用，不必退化成逐条请求。
                batch.size == 1 && slice.size > 1 -> {
                    val split = batch[0].split("\n")
                    if (split.size == slice.size) {
                        split.forEachIndexed { offset, text -> result[start + offset] = text }
                    } else {
                        requestEach(slice, result, start, from, to, config)
                    }
                }

                // 真对不上（译文改变了行数），只能逐条保证不错位
                else -> requestEach(slice, result, start, from, to, config)
            }

            start = end
        }

        result.map { it.orEmpty() }
    }

    /** 兜底：逐条请求，保证译文与原文一一对应 */
    private fun requestEach(
        slice: List<String>,
        result: Array<String?>,
        start: Int,
        from: String,
        to: String,
        config: ApiConfig
    ) {
        slice.forEachIndexed { offset, single ->
            val one = request(single, from, to, config)
            result[start + offset] = one.firstOrNull() ?: ""
        }
    }

    /** 发一次请求，返回按行拆分的译文。attempt 用于 54003 限流后的重试 */
    private fun request(
        q: String,
        from: String,
        to: String,
        config: ApiConfig,
        attempt: Int = 0
    ): List<String> {
        throttle()
        val salt = System.currentTimeMillis().toString()
        val sign = md5(config.appId + q + salt + config.secretKey)

        val form = buildList {
            add("q" to q)
            add("from" to from)
            add("to" to to)
            add("appid" to config.appId)
            add("salt" to salt)
            add("sign" to sign)
        }.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, "UTF-8")}" }

        val conn = (URL(API_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }

        try {
            conn.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }

            Log.d(TAG, "POST q=${q.take(40)} from=$from to=$to appid=${config.appId}")

            if (conn.responseCode !in 200..299) {
                throw IOException("百度接口 HTTP ${conn.responseCode}")
            }

            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            Log.d(TAG, "resp: ${raw.take(300)}")
            val json = JSONObject(raw)

            val errorCode = json.optString("error_code")
            if (errorCode.isNotEmpty()) {
                // 54003 = 访问频率受限。逐次翻倍间隔再重试，仍失败才向上抛
                if (errorCode == "54003" && attempt < 2) {
                    intervalMs = (intervalMs * 2).coerceAtMost(MAX_INTERVAL_MS)
                    Thread.sleep(intervalMs)
                    return request(q, from, to, config, attempt + 1)
                }
                throw IOException(describeError(errorCode))
            }

            val arr = json.optJSONArray("trans_result")
                ?: throw IOException("百度返回缺少 trans_result 字段")

            return List(arr.length()) { i -> arr.getJSONObject(i).optString("dst") }
        } finally {
            conn.disconnect()
        }
    }

    /** 保证两次请求之间至少间隔 intervalMs */
    private fun throttle() {
        val now = SystemClock.elapsedRealtime()
        val wait = intervalMs - (now - lastRequestAt)
        if (wait > 0) Thread.sleep(wait)
        lastRequestAt = SystemClock.elapsedRealtime()
    }

    private fun md5(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** 把标准语言代码转成百度用的代码 */
    private fun mapLanguage(code: String): String = when (code.lowercase()) {
        "", "auto" -> "auto"
        "ja", "jp" -> "jp"
        "ko", "kr" -> "kor"
        "fr" -> "fra"
        "es" -> "spa"
        "ar" -> "ara"
        "vi" -> "vie"
        "zh", "zh-cn" -> "zh"
        else -> code.lowercase()
    }

    private fun describeError(code: String): String = when (code) {
        "52001" -> "请求超时，稍后重试"
        "52002" -> "百度系统错误，稍后重试"
        "52003" -> "APP ID 无效，或翻译服务未开通"
        "54000" -> "必填参数为空"
        "54001" -> "签名错误，检查密钥是否填对（密钥不是 APP ID）"
        "54003" -> "调用频率超限，个人认证后每秒可 10 次"
        "54004" -> "账户余额不足"
        "54005" -> "长文本请求过于频繁"
        "58000" -> "客户端 IP 非法"
        "58001" -> "译文语言方向不支持"
        "58002" -> "服务当前已关闭"
        "90107" -> "认证未通过或尚未生效"
        else -> "百度错误码 $code"
    }

    companion object {
        private const val TAG = "BaiduEngine"
        private const val API_URL = "https://fanyi-api.baidu.com/api/trans/vip/translate"

        /** 个人认证后单次上限 6000，这里留余量 */
        private const val MAX_QUERY_CHARS = 4000

        /** 实名认证后 QPS=10，110ms 一次 */
        private const val BASE_INTERVAL_MS = 110L

        /** 撞限流时最多退避到这个间隔（对应 QPS≈1） */
        private const val MAX_INTERVAL_MS = 1_200L
    }
}
