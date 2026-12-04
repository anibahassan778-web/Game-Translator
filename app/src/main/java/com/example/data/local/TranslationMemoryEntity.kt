package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "translation_memory",
    indices = [
        Index(
            value = ["normalizedKey", "sourceLang", "targetLang", "gamePackage"],
            unique = true
        )
    ]
)
data class TranslationMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val normalizedKey: String,
    val sourceText: String,
    val translatedText: String,
    val sourceLang: String,
    val targetLang: String,
    val engineLabel: String,
    val gamePackage: String,
    val hitCount: Int = 1,
    val updatedAt: Long = System.currentTimeMillis()
)
