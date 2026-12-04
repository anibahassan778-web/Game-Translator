package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TranslationMemoryDao {
    @Query("SELECT * FROM translation_memory ORDER BY updatedAt DESC LIMIT 500")
    fun observeAll(): Flow<List<TranslationMemoryEntity>>

    @Query("SELECT COUNT(*) FROM translation_memory WHERE gamePackage = :gamePackage")
    fun observeCountForGame(gamePackage: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM translation_memory")
    fun observeTotalCount(): Flow<Int>

    @Query(
        "SELECT * FROM translation_memory " +
            "WHERE (gamePackage = :gamePackage OR gamePackage = '') " +
            "AND targetLang = :targetLang " +
            "ORDER BY hitCount DESC LIMIT 400"
    )
    suspend fun getPreloadEntries(gamePackage: String, targetLang: String): List<TranslationMemoryEntity>

    @Query(
        "SELECT * FROM translation_memory " +
            "WHERE normalizedKey = :normalizedKey " +
            "AND sourceLang = :sourceLang " +
            "AND targetLang = :targetLang " +
            "AND (gamePackage = :gamePackage OR gamePackage = '') " +
            "ORDER BY CASE WHEN gamePackage = :gamePackage THEN 0 ELSE 1 END LIMIT 1"
    )
    suspend fun findExact(
        normalizedKey: String,
        sourceLang: String,
        targetLang: String,
        gamePackage: String
    ): TranslationMemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<TranslationMemoryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSingle(entry: TranslationMemoryEntity)

    @Query("UPDATE translation_memory SET translatedText = :newText, engineLabel = 'Custom Glossary', updatedAt = :timestamp WHERE id = :id")
    suspend fun updateTranslationText(id: Long, newText: String, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE translation_memory SET hitCount = hitCount + 1, updatedAt = :timestamp WHERE id = :id")
    suspend fun incrementHit(id: Long, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM translation_memory WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM translation_memory")
    suspend fun clearAll()
}
