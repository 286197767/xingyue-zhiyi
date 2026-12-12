package com.xingyue.zhiyi.core

/**
 * 译文缓存：同一段文字反复出现时（游戏、漫画、界面文案）直接命中，省掉一次网络往返。
 * LRU + 线程安全，纯内存实现；需要跨进程持久化时再换成 Room 或 DataStore。
 */
class TranslationCache(private val maxEntries: Int = 512) {

    private val lru = object : LinkedHashMap<String, String>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun get(text: String, from: String, to: String): String? = lru[key(text, from, to)]

    @Synchronized
    fun put(text: String, from: String, to: String, translated: String) {
        lru[key(text, from, to)] = translated
    }

    @Synchronized
    fun clear() = lru.clear()

    @Synchronized
    fun size(): Int = lru.size

    private fun key(text: String, from: String, to: String) = "$from|$to|$text"
}
