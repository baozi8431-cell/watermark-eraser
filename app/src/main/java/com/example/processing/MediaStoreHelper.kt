package com.example.processing

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.model.ExportFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Handles zero-permission Photo Picker bitmap decoding (with EXIF rotation),
 * saving processed outputs to MediaStore Gallery, caching thumbnails, and sharing via FileProvider.
 */
object MediaStoreHelper {

  fun getProcessedDir(context: Context): File =
    File(context.filesDir, "processed").apply { mkdirs() }

  suspend fun decodeSampledBitmap(
    context: Context,
    uri: Uri,
    maxDimension: Int = 1440,
  ): Bitmap? =
    withContext(Dispatchers.IO) {
      try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
          BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

        var sample = 1
        while (max(bounds.outWidth / sample, bounds.outHeight / sample) > maxDimension * 1.4f) {
          sample *= 2
        }

        val decodeOpts =
          BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
          }
        val decoded =
          context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
          } ?: return@withContext null

        val orientation =
          runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
              ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
              )
            } ?: ExifInterface.ORIENTATION_NORMAL
          }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val rotated = rotateBitmapIfNeeded(decoded, orientation)
        val m = max(rotated.width, rotated.height)
        if (m > maxDimension) {
          val scale = maxDimension.toFloat() / m
          val finalBmp =
            Bitmap.createScaledBitmap(
              rotated,
              (rotated.width * scale).roundToInt().coerceAtLeast(2),
              (rotated.height * scale).roundToInt().coerceAtLeast(2),
              true,
            )
          if (finalBmp !== rotated) rotated.recycle()
          finalBmp
        } else {
          rotated
        }
      } catch (_: Exception) {
        null
      }
    }

  private fun rotateBitmapIfNeeded(bitmap: Bitmap, orientation: Int): Bitmap {
    val angle =
      when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
      }
    if (angle == 0f) return bitmap
    val matrix = Matrix().apply { postRotate(angle) }
    val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (rotated !== bitmap) bitmap.recycle()
    return rotated
  }

  suspend fun saveBitmapToAppStorage(
    context: Context,
    bitmap: Bitmap,
    format: ExportFormat,
    quality: Int = 95,
    prefix: String = "img",
  ): File =
    withContext(Dispatchers.IO) {
      val dir = getProcessedDir(context)
      val file = File(dir, "${prefix}_${System.currentTimeMillis()}.${format.extension}")
      FileOutputStream(file).use { out ->
        val compressFormat =
          if (format == ExportFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        bitmap.compress(compressFormat, quality.coerceIn(70, 100), out)
      }
      file
    }

  suspend fun saveVideoThumbnail(context: Context, videoFile: File): File? =
    withContext(Dispatchers.IO) {
      val retriever = MediaMetadataRetriever()
      try {
        retriever.setDataSource(videoFile.absolutePath)
        val frame =
          retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            ?: return@withContext null
        val thumb =
          if (max(frame.width, frame.height) > 480) {
            val scale = 480f / max(frame.width, frame.height)
            Bitmap.createScaledBitmap(
              frame,
              (frame.width * scale).roundToInt().coerceAtLeast(1),
              (frame.height * scale).roundToInt().coerceAtLeast(1),
              true,
            ).also { if (it !== frame) frame.recycle() }
          } else {
            frame
          }
        val file =
          File(getProcessedDir(context), "thumb_${System.currentTimeMillis()}.jpg")
        FileOutputStream(file).use { out ->
          thumb.compress(Bitmap.CompressFormat.JPEG, 86, out)
        }
        thumb.recycle()
        file
      } catch (_: Exception) {
        null
      } finally {
        runCatching { retriever.release() }
      }
    }

  suspend fun exportImageToGallery(
    context: Context,
    sourceFile: File,
    mimeType: String,
    extension: String,
  ): Result<Uri> =
    withContext(Dispatchers.IO) {
      try {
        val displayName = "ClearFrame_${System.currentTimeMillis()}.$extension"
        val values =
          ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
              put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/ClearFrame")
              put(MediaStore.Images.Media.IS_PENDING, 1)
            }
          }
        val resolver = context.contentResolver
        val uri =
          resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return@withContext Result.failure(IllegalStateException("无法创建相册文件"))

        resolver.openOutputStream(uri)?.use { out ->
          FileInputStream(sourceFile).use { input -> input.copyTo(out) }
        } ?: return@withContext Result.failure(IllegalStateException("无法写入相册文件"))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          values.clear()
          values.put(MediaStore.Images.Media.IS_PENDING, 0)
          resolver.update(uri, values, null, null)
        }
        Result.success(uri)
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  suspend fun exportVideoToGallery(context: Context, sourceFile: File): Result<Uri> =
    withContext(Dispatchers.IO) {
      try {
        val displayName = "ClearFrame_${System.currentTimeMillis()}.mp4"
        val values =
          ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
              put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/ClearFrame")
              put(MediaStore.Video.Media.IS_PENDING, 1)
            }
          }
        val resolver = context.contentResolver
        val uri =
          resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: return@withContext Result.failure(IllegalStateException("无法创建视频相册文件"))

        resolver.openOutputStream(uri)?.use { out ->
          FileInputStream(sourceFile).use { input -> input.copyTo(out) }
        } ?: return@withContext Result.failure(IllegalStateException("无法写入视频相册文件"))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          values.clear()
          values.put(MediaStore.Video.Media.IS_PENDING, 0)
          resolver.update(uri, values, null, null)
        }
        Result.success(uri)
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  fun shareMediaFile(context: Context, file: File, mimeType: String) {
    val uri =
      FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent =
      Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    context.startActivity(Intent.createChooser(intent, "分享无水印作品"))
  }

  fun computeStorageBytes(context: Context): Long {
    val processed = getProcessedDir(context).walkTopDown().filter { it.isFile }.sumOf { it.length() }
    val samples =
      File(context.cacheDir, "samples").let { dir ->
        if (dir.exists()) dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L
      }
    return processed + samples
  }

  fun clearTempCache(context: Context) {
    File(context.cacheDir, "samples").deleteRecursively()
  }

  fun formatBytes(bytes: Long): String =
    when {
      bytes < 1024L -> "${bytes} B"
      bytes < 1024L * 1024L -> "${"%.1f".format(bytes / 1024f)} KB"
      else -> "${"%.1f".format(bytes / (1024f * 1024f))} MB"
    }

  fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%02d:%02d".format(min, sec)
  }
}
