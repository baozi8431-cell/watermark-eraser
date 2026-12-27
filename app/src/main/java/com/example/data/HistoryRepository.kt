package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

class HistoryRepository(private val dao: HistoryDao) {

  val allItems: Flow<List<HistoryEntity>> = dao.observeAll()

  suspend fun insert(entity: HistoryEntity): Long = dao.insert(entity)

  suspend fun delete(item: HistoryEntity) {
    withContext(Dispatchers.IO) {
      runCatching { File(item.outputPath).delete() }
      if (item.thumbnailPath != item.outputPath) {
        runCatching { File(item.thumbnailPath).delete() }
      }
    }
    dao.deleteById(item.id)
  }

  suspend fun clearAll(items: List<HistoryEntity>) {
    withContext(Dispatchers.IO) {
      items.forEach { item ->
        runCatching { File(item.outputPath).delete() }
        if (item.thumbnailPath != item.outputPath) {
          runCatching { File(item.thumbnailPath).delete() }
        }
      }
    }
    dao.clearAll()
  }
}
