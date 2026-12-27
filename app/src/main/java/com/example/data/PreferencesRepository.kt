package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.ExportFormat
import com.example.model.RemovalMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "clearframe_prefs")

data class UserSettings(
  val exportFormat: ExportFormat = ExportFormat.PNG,
  val jpegQuality: Int = 94,
  val defaultVideoMode: RemovalMode = RemovalMode.TRUE_UNBLEND,
  val videoMaxHeight: Int = 1280,
)

class PreferencesRepository(private val context: Context) {

  private object Keys {
    val EXPORT_FORMAT = stringPreferencesKey("export_format")
    val JPEG_QUALITY = intPreferencesKey("jpeg_quality")
    val DEFAULT_VIDEO_MODE = stringPreferencesKey("default_video_mode")
    val VIDEO_MAX_HEIGHT = intPreferencesKey("video_max_height")
  }

  val settings: Flow<UserSettings> =
    context.settingsDataStore.data.map { prefs ->
      val fmt =
        prefs[Keys.EXPORT_FORMAT]?.let { name ->
          ExportFormat.entries.firstOrNull { it.name == name }
        } ?: ExportFormat.PNG
      val mode =
        prefs[Keys.DEFAULT_VIDEO_MODE]?.let { name ->
          RemovalMode.entries.firstOrNull { it.name == name }
        } ?: RemovalMode.TRUE_UNBLEND
      UserSettings(
        exportFormat = fmt,
        jpegQuality = (prefs[Keys.JPEG_QUALITY] ?: 94).coerceIn(75, 100),
        defaultVideoMode = mode,
        videoMaxHeight = prefs[Keys.VIDEO_MAX_HEIGHT] ?: 1280,
      )
    }

  suspend fun setExportFormat(format: ExportFormat) {
    context.settingsDataStore.edit { it[Keys.EXPORT_FORMAT] = format.name }
  }

  suspend fun setJpegQuality(quality: Int) {
    context.settingsDataStore.edit { it[Keys.JPEG_QUALITY] = quality.coerceIn(75, 100) }
  }

  suspend fun setDefaultVideoMode(mode: RemovalMode) {
    context.settingsDataStore.edit { it[Keys.DEFAULT_VIDEO_MODE] = mode.name }
  }

  suspend fun setVideoMaxHeight(maxDim: Int) {
    context.settingsDataStore.edit { it[Keys.VIDEO_MAX_HEIGHT] = maxDim }
  }
}
