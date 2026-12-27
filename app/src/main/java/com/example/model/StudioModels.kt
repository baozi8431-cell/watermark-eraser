package com.example.model

import androidx.compose.runtime.Immutable
import java.util.UUID

enum class MediaKind(val label: String) {
  IMAGE("图片"),
  VIDEO("视频"),
}

enum class RemovalMode(val label: String, val subtitle: String) {
  TRUE_UNBLEND("无痕还原", "反透明还原底图细节，不模糊不遮挡"),
  SMART_LOGO("笔画修补", "仅擦除极厚/不透明文字笔画"),
  SMART_INPAINT("整块修补", "周边像素多尺度融合填充整块区域"),
  SOFT_BLUR("柔和模糊", "羽化高斯平滑遮盖"),
  MOSAIC("像素马赛克", "规整网格马赛克遮盖"),
  CROP("边框裁剪", "无损裁掉边缘水印区域"),
}

enum class WatermarkTone(val label: String) {
  AUTO("自动"),
  LIGHT("浅色水印"),
  DARK("深色水印"),
}

enum class CornerPreset(val label: String) {
  TOP_LEFT("左上角"),
  BOTTOM_RIGHT("右下角"),
  TOP_RIGHT("右上角"),
  BOTTOM_LEFT("左下角"),
  BOTH_DIAG("左上+右下"),
}

enum class ImageTool(val label: String) {
  BRUSH("画笔"),
  ERASER("橡皮"),
  BOX("框选"),
  CROP("裁剪"),
}

enum class ExportFormat(val label: String, val extension: String, val mimeType: String) {
  PNG("无损 PNG", "png", "image/png"),
  JPEG("高清 JPG", "jpg", "image/jpeg"),
}

@Immutable
data class NormalizedPoint(val x: Float, val y: Float)

@Immutable
data class BrushStroke(
  val id: String = UUID.randomUUID().toString(),
  val points: List<NormalizedPoint>,
  val radiusNormalized: Float,
  val isEraser: Boolean = false,
)

@Immutable
data class NormalizedRegion(
  val id: String = UUID.randomUUID().toString(),
  val left: Float,
  val top: Float,
  val right: Float,
  val bottom: Float,
) {
  val width: Float
    get() = (right - left).coerceAtLeast(0f)

  val height: Float
    get() = (bottom - top).coerceAtLeast(0f)

  fun normalized(): NormalizedRegion {
    val l = minOf(left, right).coerceIn(0f, 1f)
    val r = maxOf(left, right).coerceIn(0f, 1f)
    val t = minOf(top, bottom).coerceIn(0f, 1f)
    val b = maxOf(top, bottom).coerceIn(0f, 1f)
    return copy(left = l, top = t, right = r, bottom = b)
  }

  fun isValid(): Boolean = width > 0.01f && height > 0.01f

  companion object {
    val FULL = NormalizedRegion(id = "crop_full", left = 0f, top = 0f, right = 1f, bottom = 1f)
  }
}

sealed interface AppScreen {
  data object Home : AppScreen

  data object ImageEditor : AppScreen

  data object VideoEditor : AppScreen
}

enum class BottomTab(val label: String) {
  STUDIO("工作台"),
  HISTORY("记录"),
  SETTINGS("设置"),
}

enum class HistoryFilter(val label: String) {
  ALL("全部"),
  IMAGE("图片"),
  VIDEO("视频"),
}

@Immutable
data class ProcessingStatus(
  val isProcessing: Boolean = false,
  val progress: Float = 0f,
  val label: String = "",
)

@Immutable
data class VideoMetadata(
  val width: Int,
  val height: Int,
  val durationMs: Long,
  val frameRate: Int,
  val rotation: Int,
)
