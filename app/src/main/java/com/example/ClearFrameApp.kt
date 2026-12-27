package com.example

import android.app.Application
import com.example.data.AppDatabase
import com.example.data.HistoryRepository
import com.example.data.PreferencesRepository

class ClearFrameApp : Application() {
  lateinit var historyRepository: HistoryRepository
    private set

  lateinit var preferencesRepository: PreferencesRepository
    private set

  override fun onCreate() {
    super.onCreate()
    val db = AppDatabase.getInstance(this)
    historyRepository = HistoryRepository(db.historyDao())
    preferencesRepository = PreferencesRepository(this)
  }
}
