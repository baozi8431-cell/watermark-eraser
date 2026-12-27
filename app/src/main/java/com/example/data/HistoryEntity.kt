package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "processed_history")
data class HistoryEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val title: String,
  val mediaKind: String, // "IMAGE" or "VIDEO"
  val removalMode: String, // RemovalMode.name
  val outputPath: String,
  val thumbnailPath: String,
  val width: Int,
  val height: Int,
  val durationMs: Long = 0L,
  val fileSizeBytes: Long = 0L,
  val mimeType: String,
  val extension: String,
  val createdAt: Long = System.currentTimeMillis(),
)
