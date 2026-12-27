package com.example.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import com.example.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.min

/**
 * Generates real local watermarked sample assets from bundled photography so users can
 * immediately test both image and video watermark removal even on an empty gallery.
 */
object DemoMediaGenerator {

  private const val MIME_AVC = MediaFormat.MIMETYPE_VIDEO_AVC
  private const val TIMEOUT_US = 10_000L

  suspend fun getCornerSampleImage(context: Context): Bitmap =
    withContext(Dispatchers.Default) {
      val opts = BitmapFactory.Options().apply { inMutable = true }
      val raw = BitmapFactory.decodeResource(context.resources, R.drawable.img_sample_corner, opts)
      raw.copy(Bitmap.Config.ARGB_8888, true)
    }

  suspend fun getOrCopyCornerSampleVideo(context: Context): Result<File> =
    withContext(Dispatchers.IO) {
      runCatching {
        val dir = File(context.cacheDir, "samples").apply { mkdirs() }
        val out = File(dir, "sample_corner_video.mp4")
        if (!out.exists() || out.length() < 10_000L) {
          context.resources.openRawResource(R.raw.sample_corner_video).use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
          }
        }
        out
      }
    }

  suspend fun getOrCreateSampleImage(context: Context): Bitmap =
    withContext(Dispatchers.Default) {
      val opts = BitmapFactory.Options().apply { inMutable = true }
      val raw = BitmapFactory.decodeResource(context.resources, R.drawable.img_sample_photo, opts)
      val scaled =
        if (raw.width > 1280 || raw.height > 1280) {
          val scale = 1280f / maxOf(raw.width, raw.height)
          val s =
            Bitmap.createScaledBitmap(
              raw,
              (raw.width * scale).toInt(),
              (raw.height * scale).toInt(),
              true,
            )
          if (s !== raw) raw.recycle()
          s.copy(Bitmap.Config.ARGB_8888, true)
        } else {
          raw.copy(Bitmap.Config.ARGB_8888, true)
        }

      drawWatermarkBadge(
        canvas = Canvas(scaled),
        width = scaled.width,
        height = scaled.height,
        label = "SAMPLE · 净影示例",
      )
      scaled
    }

  suspend fun getOrCreateSampleVideo(
    context: Context,
    onProgress: (Float) -> Unit = {},
  ): Result<File> =
    withContext(Dispatchers.Default) {
      val dir = File(context.cacheDir, "samples").apply { mkdirs() }
      val outFile = File(dir, "demo_watermarked_clip.mp4")
      if (outFile.exists() && outFile.length() > 10_000L) {
        onProgress(1f)
        return@withContext Result.success(outFile)
      }

      val choice =
        VideoWatermarkProcessor.selectAvcEncoderAndColorFormat()
          ?: return@withContext Result.failure(IllegalStateException("当前设备不支持 H.264 视频编码"))

      val w = 640
      val h = 360
      val fps = 16
      val totalFrames = fps * 4 // 4 seconds clip

      val source =
        BitmapFactory.decodeResource(context.resources, R.drawable.img_video_poster)
          ?: return@withContext Result.failure(IllegalStateException("示例素材加载失败"))

      var encoder: MediaCodec? = null
      var encoderReleased = false
      var muxer: MediaMuxer? = null
      var muxerStarted = false
      var muxerStopped = false
      var muxerReleased = false
      var samplesWritten = 0

      fun safeStopAndReleaseMuxer() {
        val active = muxer ?: return
        if (muxerStarted && !muxerStopped) {
          muxerStopped = true
          if (samplesWritten > 0) {
            runCatching { active.stop() }
          }
        }
        if (!muxerReleased) {
          muxerReleased = true
          runCatching { active.release() }
        }
        muxer = null
      }

      try {
        val format =
          MediaFormat.createVideoFormat(MIME_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, choice.colorFormat)
            setInteger(
              MediaFormat.KEY_BIT_RATE,
              VideoWatermarkProcessor.estimateBitrate(w, h, fps),
            )
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
          }

        val activeEncoder =
          MediaCodec.createByCodecName(choice.codecName).also {
            it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            it.start()
          }
        encoder = activeEncoder

        var outputFormat: MediaFormat? = null
        var trackIndex = -1
        var lastPtsUs = -1L
        val info = MediaCodec.BufferInfo()

        val frameBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frameBitmap)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val argb = IntArray(w * h)
        val yuv = ByteArray(w * h * 3 / 2)

        fun drain(eos: Boolean) {
          var eosQueued = !eos
          var tryAgainCount = 0
          while (true) {
            if (!eosQueued) {
              val inIdx = activeEncoder.dequeueInputBuffer(TIMEOUT_US)
              if (inIdx >= 0) {
                activeEncoder.queueInputBuffer(
                  inIdx,
                  0,
                  0,
                  maxOf(lastPtsUs + 1_000L, (totalFrames * 1_000_000L) / fps),
                  MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                )
                eosQueued = true
              }
            }
            val outIdx = activeEncoder.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
              outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                if (!eos) break
                tryAgainCount++
                if (tryAgainCount > 150) break
              }
              outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                tryAgainCount = 0
                outputFormat = activeEncoder.outputFormat
              }
              outIdx >= 0 -> {
                tryAgainCount = 0
                val buf = activeEncoder.getOutputBuffer(outIdx)
                val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                val isEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                if (buf != null && info.size > 0 && !isConfig) {
                  buf.position(info.offset)
                  buf.limit(info.offset + info.size)
                  val safePts =
                    if (info.presentationTimeUs <= lastPtsUs) lastPtsUs + 1_000L
                    else info.presentationTimeUs
                  val cleanFlags =
                    if ((info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) {
                      MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                      0
                    }
                  val sampleInfo = MediaCodec.BufferInfo().apply {
                    set(info.offset, info.size, safePts, cleanFlags)
                  }
                  if (!muxerStarted) {
                    val fmt = outputFormat ?: runCatching { activeEncoder.outputFormat }.getOrNull()
                    if (fmt != null) {
                      val started =
                        runCatching {
                          val m =
                            MediaMuxer(
                              outFile.absolutePath,
                              MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
                            )
                          muxer = m
                          trackIndex = m.addTrack(fmt)
                          m.start()
                          muxerStarted = true
                          m.writeSampleData(trackIndex, buf, sampleInfo)
                          samplesWritten++
                          lastPtsUs = safePts
                        }.isSuccess
                      if (!started) safeStopAndReleaseMuxer()
                    }
                  } else {
                    val active = muxer
                    if (active != null && trackIndex >= 0) {
                      lastPtsUs = safePts
                      active.writeSampleData(trackIndex, buf, sampleInfo)
                      samplesWritten++
                    }
                  }
                }
                activeEncoder.releaseOutputBuffer(outIdx, false)
                if (isEos) break
              }
            }
          }
        }

        // Precompute slightly zoomed source crop to allow smooth cinematic horizontal pan
        val panRange = (source.width * 0.14f).toInt().coerceAtLeast(1)
        val cropW = source.width - panRange
        val cropH = (cropW * h) / w
        val cropY = ((source.height - cropH) / 2).coerceAtLeast(0)

        for (i in 0 until totalFrames) {
          coroutineContext.ensureActive()
          val t = i.toFloat() / (totalFrames - 1).coerceAtLeast(1)
          val panX = (panRange * t).toInt()
          val srcRect = Rect(panX, cropY, panX + cropW, (cropY + cropH).coerceAtMost(source.height))
          canvas.drawBitmap(source, srcRect, Rect(0, 0, w, h), paint)

          // Subtle cinematic vignette glow
          val scrim =
            Paint().apply {
              shader =
                LinearGradient(
                  0f,
                  h * 0.6f,
                  0f,
                  h.toFloat(),
                  Color.TRANSPARENT,
                  Color.argb(90, 6, 12, 20),
                  Shader.TileMode.CLAMP,
                )
            }
          canvas.drawRect(0f, h * 0.6f, w.toFloat(), h.toFloat(), scrim)

          // Fixed corner watermark stamp ready to be erased!
          drawWatermarkBadge(canvas = canvas, width = w, height = h, label = "DEMO @WATERMARK")

          frameBitmap.getPixels(argb, 0, w, 0, 0, w, h)
          VideoWatermarkProcessor.encodeArgbToYuv420(
            argb,
            w,
            h,
            yuv,
            semiPlanar = choice.isSemiPlanar,
          )

          var inIdx = -1
          var tries = 0
          while (inIdx < 0 && tries < 30) {
            drain(false)
            inIdx = activeEncoder.dequeueInputBuffer(TIMEOUT_US)
            tries++
          }
          if (inIdx >= 0) {
            val inBuf: ByteBuffer = activeEncoder.getInputBuffer(inIdx) ?: continue
            inBuf.clear()
            val len = min(inBuf.capacity(), yuv.size)
            inBuf.put(yuv, 0, len)
            activeEncoder.queueInputBuffer(inIdx, 0, len, (i * 1_000_000L) / fps, 0)
          }
          drain(false)
          onProgress((i + 1).toFloat() / totalFrames.toFloat())
        }

        drain(true)
        frameBitmap.recycle()
        source.recycle()

        safeStopAndReleaseMuxer()

        if (!encoderReleased) {
          encoderReleased = true
          runCatching { activeEncoder.stop() }
          runCatching { activeEncoder.release() }
          encoder = null
        }

        if (samplesWritten == 0) {
          outFile.delete()
          return@withContext Result.failure(IllegalStateException("示例视频编码未生成有效画面"))
        }

        Result.success(outFile)
      } catch (e: Exception) {
        outFile.delete()
        Result.failure(e)
      } finally {
        if (!encoderReleased) {
          encoderReleased = true
          runCatching { encoder?.stop() }
          runCatching { encoder?.release() }
          encoder = null
        }
        safeStopAndReleaseMuxer()
      }
    }

  private fun drawWatermarkBadge(canvas: Canvas, width: Int, height: Int, label: String) {
    val textSize = (min(width, height) * 0.052f).coerceIn(16f, 48f)
    val textPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(232, 255, 255, 255)
        this.textSize = textSize
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setShadowLayer(textSize * 0.16f, 0f, textSize * 0.08f, Color.argb(130, 0, 0, 0))
      }
    val textW = textPaint.measureText(label)
    val padX = textSize * 0.72f
    val padY = textSize * 0.42f
    val boxW = textW + padX * 2f
    val boxH = textSize + padY * 2f
    val marginX = width * 0.045f
    val marginY = height * 0.06f
    val rect =
      RectF(
        width - marginX - boxW,
        height - marginY - boxH,
        width - marginX,
        height - marginY,
      )
    val bgPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(128, 12, 18, 26)
      }
    val borderPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (textSize * 0.07f).coerceAtLeast(1.5f)
        color = Color.argb(145, 255, 255, 255)
      }
    canvas.drawRoundRect(rect, boxH * 0.3f, boxH * 0.3f, bgPaint)
    canvas.drawRoundRect(rect, boxH * 0.3f, boxH * 0.3f, borderPaint)
    val fm = textPaint.fontMetrics
    val baseline = rect.centerY() - (fm.ascent + fm.descent) * 0.5f
    canvas.drawText(label, rect.left + padX, baseline, textPaint)
  }
}
