package com.xingyue.zhiyi.dict

import com.xingyue.zhiyi.core.ApiConfig
import com.xingyue.zhiyi.translate.TranslationEngines
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** 词典里的一条释义 */
data class Definition(
    val partOfSpeech: String,
    val text: String,
    val example: String? = null
)

/** 查一个词得到的结果 */
data class WordEntry(
    val word: String,
    val phonetic: String = "",
    val translations: List<String> = emptyList(),
    val definitions: List<Definition> = emptyList()
) {
    val isEmpty: Boolean get() = translations.isEmpty() && definitions.isEmpty()

    /** 存生词本时用这一条当释义 */
    val primaryMeaning: String
        get() = translations.firstOrNull()
            ?: definitions.firstOrNull()?.let { d ->
                if (d.partOfSpeech.isBlank()) d.text else "(${d.partOfSpeech}) ${d.text}"
            }.orEmpty()
}

/**
 * 单词查询。两路并发：
 *  1. 走当前配置的翻译引擎拿中文释义（百度/自定义都行）
 *  2. 英文单词额外查 dictionaryapi.dev，拿音标、词性、英英释义——这个接口免费无需 Key
 *
 * 第二步失败不影响第一步，最差也有中文翻译可用。
 */
class DictionaryEngine(private val configProvider: () -> ApiConfig) {

    suspend fun lookup(word: String): WordEntry = coroutineScope {
        val clean = word.trim().trimEnd(',', '.', '!', '?', ';', ':')
        if (clean.isEmpty()) return@coroutineScope WordEntry(word)

        val translationDeferred = async(Dispatchers.IO) {
            runCatching {
                TranslationEngines.create(configProvider)
                    .translate(listOf(clean))
                    .firstOrNull()
                    .orEmpty()
            }.getOrDefault("")
        }

        val englishDeferred = async(Dispatchers.IO) {
            runCatching { fetchEnglish(clean) }.getOrNull()
        }

        val translated = translationDeferred.await()
        val english = englishDeferred.await()

        WordEntry(
            word = clean,
            phonetic = english?.phonetic.orEmpty(),
            // 注意不要把「译文==原文」当作无效：中文查中文时必然相同，
            // 过滤掉会导致中文词永远查不到释义
            translations = listOfNotNull(translated.takeIf { it.isNotBlank() }),
            definitions = english?.definitions.orEmpty()
        )
    }

    private suspend fun fetchEnglish(word: String): EnglishInfo? = withContext(Dispatchers.IO) {
        // 只有纯英文词才值得查英英词典
        if (!word.matches(Regex("[A-Za-z][A-Za-z' -]*"))) return@withContext null

        val url = "https://api.dictionaryapi.dev/api/v2/entries/en/${URLEncoder.encode(word, "UTF-8")}"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 6_000
            readTimeout = 6_000
            setRequestProperty("Accept", "application/json")
        }

        try {
            if (conn.responseCode !in 200..299) return@withContext null
            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONArray(raw)
            if (arr.length() == 0) return@withContext null

            val entry = arr.getJSONObject(0)

            val phonetic = entry.optString("phonetic").ifBlank {
                entry.optJSONArray("phonetics")?.let { ps ->
                    (0 until ps.length())
                        .map { ps.getJSONObject(it).optString("text") }
                        .firstOrNull { it.isNotBlank() }
                        .orEmpty()
                }.orEmpty()
            }

            val definitions = mutableListOf<Definition>()
            entry.optJSONArray("meanings")?.let { meanings ->
                for (i in 0 until meanings.length()) {
                    val meaning = meanings.getJSONObject(i)
                    val pos = meaning.optString("partOfSpeech")
                    meaning.optJSONArray("definitions")?.let { defs ->
                        // 每种词性最多两条，避免卡片太长
                        for (j in 0 until minOf(defs.length(), 2)) {
                            val d = defs.getJSONObject(j)
                            definitions += Definition(
                                partOfSpeech = pos,
                                text = d.optString("definition"),
                                example = d.optString("example").takeIf { it.isNotBlank() }
                            )
                        }
                    }
                    if (definitions.size >= 3) break
                }
            }

            EnglishInfo(phonetic, definitions.take(3))
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private data class EnglishInfo(val phonetic: String, val definitions: List<Definition>)
}
