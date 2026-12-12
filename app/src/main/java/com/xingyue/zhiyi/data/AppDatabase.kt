package com.xingyue.zhiyi.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * 本地数据库：查询历史 + 生词本。
 *
 * 用原生 SQLiteOpenHelper 而不是 Room，是为了不引入 KSP 注解处理器——
 * 这个项目只有两张表、几个查询，手写 SQL 更轻，也不会带来版本兼容风险。
 */
class AppDatabase private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, NAME, null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_HISTORY (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                source TEXT NOT NULL,
                translated TEXT NOT NULL,
                kind TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_history_time ON $TABLE_HISTORY(created_at DESC)")

        db.execSQL(
            """
            CREATE TABLE $TABLE_VOCAB (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                word TEXT NOT NULL UNIQUE,
                meaning TEXT NOT NULL,
                phonetic TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_vocab_word ON $TABLE_VOCAB(word)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // 目前只有 v1，将来加字段时在这里按版本迁移
    }

    // ---------- 历史 ----------

    fun insertHistory(source: String, translated: String, kind: String) {
        val values = ContentValues().apply {
            put("source", source)
            put("translated", translated)
            put("kind", kind)
            put("created_at", System.currentTimeMillis())
        }
        runCatching { writableDatabase.insert(TABLE_HISTORY, null, values) }
    }

    fun queryHistory(limit: Int = 200): List<HistoryItem> {
        val result = mutableListOf<HistoryItem>()
        runCatching {
            readableDatabase.query(
                TABLE_HISTORY, null, null, null, null, null,
                "created_at DESC", limit.toString()
            ).use { c ->
                while (c.moveToNext()) {
                    result += HistoryItem(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        source = c.getString(c.getColumnIndexOrThrow("source")),
                        translated = c.getString(c.getColumnIndexOrThrow("translated")),
                        kind = c.getString(c.getColumnIndexOrThrow("kind")),
                        createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"))
                    )
                }
            }
        }
        return result
    }

    fun deleteHistory(id: Long) {
        runCatching { writableDatabase.delete(TABLE_HISTORY, "id = ?", arrayOf(id.toString())) }
    }

    fun clearHistory() {
        runCatching { writableDatabase.delete(TABLE_HISTORY, null, null) }
    }

    // ---------- 生词本 ----------

    /** @return false 表示这个词已经在生词本里了 */
    fun insertWord(word: String, meaning: String, phonetic: String): Boolean {
        val values = ContentValues().apply {
            put("word", word)
            put("meaning", meaning)
            put("phonetic", phonetic)
            put("created_at", System.currentTimeMillis())
        }
        return runCatching {
            writableDatabase.insertWithOnConflict(
                TABLE_VOCAB, null, values, SQLiteDatabase.CONFLICT_ABORT
            ) != -1L
        }.getOrDefault(false)
    }

    fun queryWords(): List<VocabularyItem> {
        val result = mutableListOf<VocabularyItem>()
        runCatching {
            readableDatabase.query(
                TABLE_VOCAB, null, null, null, null, null, "created_at DESC"
            ).use { c ->
                while (c.moveToNext()) {
                    result += VocabularyItem(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        word = c.getString(c.getColumnIndexOrThrow("word")),
                        meaning = c.getString(c.getColumnIndexOrThrow("meaning")),
                        phonetic = c.getString(c.getColumnIndexOrThrow("phonetic")),
                        createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"))
                    )
                }
            }
        }
        return result
    }

    fun deleteWord(id: Long) {
        runCatching { writableDatabase.delete(TABLE_VOCAB, "id = ?", arrayOf(id.toString())) }
    }

    companion object {
        private const val NAME = "xingyue.db"
        private const val VERSION = 1
        private const val TABLE_HISTORY = "history"
        private const val TABLE_VOCAB = "vocabulary"

        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: AppDatabase(context).also { instance = it }
            }
    }
}

data class HistoryItem(
    val id: Long,
    val source: String,
    val translated: String,
    val kind: String,
    val createdAt: Long
)

data class VocabularyItem(
    val id: Long,
    val word: String,
    val meaning: String,
    val phonetic: String,
    val createdAt: Long
)
