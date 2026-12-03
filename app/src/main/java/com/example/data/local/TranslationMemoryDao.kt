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
            "WHERE gamePackage = :gamePackage OR gamePackage = '' " +
            "ORDER BY hitCount DESC LIMIT 400"
    )
    suspend fun getPreloadEntries(gamePackage: String): List<TranslationMemoryEntity>

    @Query(
        "SELECT * FROM translation_memory " +
            "WHERE normalizedKey = :normalizedKey AND (gamePackage = :gamePackage OR gamePackage = '') " +
            "ORDER BY CASE WHEN gamePackage = :gamePackage THEN 0 ELSE 1 END LIMIT 1"
    )
    suspend fun findExact(normalizedKey: String, gamePackage: String): TranslationMemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: TranslationMemoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<TranslationMemoryEntity>)

    @Query("UPDATE translation_memory SET hitCount = hitCount + 1, updatedAt = :timestamp WHERE id = :id")
    suspend fun incrementHit(id: Long, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM translation_memory WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM translation_memory")
    suspend fun clearAll()
}
