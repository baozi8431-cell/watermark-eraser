package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {
  @Query("SELECT * FROM processed_history ORDER BY createdAt DESC")
  fun observeAll(): Flow<List<HistoryEntity>>

  @Query("SELECT * FROM processed_history WHERE mediaKind = :kind ORDER BY createdAt DESC")
  fun observeByKind(kind: String): Flow<List<HistoryEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: HistoryEntity): Long

  @Query("DELETE FROM processed_history WHERE id = :id")
  suspend fun deleteById(id: Long)

  @Query("DELETE FROM processed_history")
  suspend fun clearAll()
}
