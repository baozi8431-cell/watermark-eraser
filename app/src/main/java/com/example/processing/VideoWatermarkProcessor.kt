package com.example.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import com.example.model.NormalizedRegion
import com.example.model.RemovalMode
import com.example.model.VideoMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Real on-device MP4 video watermark removal engine.
 *
 * Uses MediaMetadataRetriever for rotation-aware frame extraction and MediaCodec ByteBuffer
 * H.264 encoding (NV12/I420) with deterministic presentationTimeUs so video stays perfectly
 * in sync with the original audio track copied verbatim via MediaExtractor + MediaMuxer.
 */
object VideoWatermarkProcessor {

  private const val MIME_AVC = MediaFormat.MIMETYPE_VIDEO_AVC
  private const val TIMEOUT_US = 10_000L

  suspend fun readMetadata(context: Context, uri: Uri): VideoMetadata? =
    withContext(Dispatchers.IO) {
      val retriever = MediaMetadataRetriever()
      try {
        retriever.setDataSource(context, uri)
        val rawW =
          retriever
            .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            ?.toIntOrNull() ?: return@withContext null
        val rawH =
          retriever
            .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            ?.toIntOrNull() ?: return@withContext null
        val rotation =
          retriever
            .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            ?.toIntOrNull() ?: 0
        val durationMs =
          retriever
            .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
        val fps =
          retriever
            .extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
            ?.toFloatOrNull()
            ?.roundToInt()
            ?.coerceIn(15, 60) ?: 24

        val rotated = rotation == 90 || rotation == 270
        val width = if (rotated) rawH else rawW
        val height = if (rotated) rawW else rawH
        VideoMetadata(
          width = width,
          height = height,
          durationMs = durationMs.coerceAtLeast(100L),
          frameRate = fps,
          rotation = rotation,
        )
      } catch (_: Exception) {
        null
      } finally {
        runCatching { retriever.release() }
      }
    }

  suspend fun extractFrame(
    context: Context,
    uri: Uri,
    timeMs: Long,
    maxSide: Int = 960,
  ): Bitmap? =
    withContext(Dispatchers.IO) {
      val retriever = MediaMetadataRetriever()
      try {
        retriever.setDataSource(context, uri)
        val frame =
          retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
            ?: retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            ?: return@withContext null
        scaleDownIfNeeded(frame, maxSide)
      } catch (_: Exception) {
        null
      } finally {
        runCatching { retriever.release() }
      }
    }

  suspend fun extractFilmstrip(
    context: Context,
    uri: Uri,
    durationMs: Long,
    count: Int = 7,
  ): List<Bitmap> =
    withContext(Dispatchers.IO) {
      val retriever = MediaMetadataRetriever()
      val frames = mutableListOf<Bitmap>()
      try {
        retriever.setDataSource(context, uri)
        val safeCount = count.coerceAtLeast(2)
        for (i in 0 until safeCount) {
          coroutineContext.ensureActive()
          val tUs =
            ((durationMs * i) / (safeCount - 1).coerceAtLeast(1))
              .coerceIn(0L, (durationMs - 10L).coerceAtLeast(0L)) * 1000L
          val bmp =
            retriever.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
              ?: continue
          val thumb = scaleDownIfNeeded(bmp, 160)
          if (thumb !== bmp) bmp.recycle()
          frames.add(thumb)
        }
      } catch (_: Exception) {
        // Return whatever thumbnails were successfully decoded
      } finally {
        runCatching { retriever.release() }
      }
      frames
    }

  suspend fun processVideo(
    context: Context,
    inputUri: Uri,
    outputFile: File,
    regions: List<NormalizedRegion>,
    crop: NormalizedRegion,
    mode: RemovalMode,
    startMs: Long,
    endMs: Long,
    targetFps: Int = 20,
    maxDimension: Int = 854,
    onProgress: (Float, String) -> Unit,
  ): Result<File> =
    withContext(Dispatchers.Default) {
      val meta =
        readMetadata(context, inputUri)
          ?: return@withContext Result.failure(IllegalStateException("无法读取视频信息"))

      val clampedCrop = crop.normalized()
      val srcW = meta.width.coerceAtLeast(16)
      val srcH = meta.height.coerceAtLeast(16)

      // Determine output resolution (even dimensions required for H.264)
      val cropW = if (mode == RemovalMode.CROP) (srcW * clampedCrop.width).roundToInt() else srcW
      val cropH = if (mode == RemovalMode.CROP) (srcH * clampedCrop.height).roundToInt() else srcH
      val scale = min(1f, maxDimension.toFloat() / max(cropW, cropH).coerceAtLeast(1))
      val outW = ((cropW * scale).roundToInt() / 2 * 2).coerceIn(160, maxDimension / 2 * 2)
      val outH = ((cropH * scale).roundToInt() / 2 * 2).coerceIn(160, maxDimension / 2 * 2)

      val fps = targetFps.coerceIn(12, 30)
      val durationMs = meta.durationMs.coerceAtLeast(200L)
      val totalFrames = max(2, ((durationMs * fps) / 1000L).toInt())
      val rangeStart = startMs.coerceIn(0L, durationMs)
      val rangeEnd = endMs.coerceIn(rangeStart, durationMs)
      val validRegions = regions.map { it.normalized() }.filter { it.isValid() }

      val retriever = MediaMetadataRetriever()
      var encoder: MediaCodec? = null
      var muxer: MediaMuxer? = null
      var muxerStarted = false
      var muxerAudioTrack = -1
      var videoSamplesWritten = 0
      var audioSamplesWritten = 0
      val audioExtractor = MediaExtractor()
      val tempOutput = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}_tmp.mp4")

      try {
        outputFile.parentFile?.mkdirs()
        if (tempOutput.exists()) tempOutput.delete()

        retriever.setDataSource(context, inputUri)

        val codecChoice = selectAvcEncoderAndColorFormat()
          ?: return@withContext Result.failure(IllegalStateException("当前设备不支持 H.264 视频编码"))

        val format =
          MediaFormat.createVideoFormat(MIME_AVC, outW, outH).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, codecChoice.colorFormat)
            setInteger(MediaFormat.KEY_BIT_RATE, estimateBitrate(outW, outH, fps))
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
          }

        val activeEncoder =
          MediaCodec.createByCodecName(codecChoice.codecName).also {
            it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            it.start()
          }
        encoder = activeEncoder

        val activeMuxer =
          MediaMuxer(tempOutput.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer = activeMuxer

        // Probe optional original audio track and verify it is MP4-muxer compatible with >= 1 readable sample
        var audioTrackIndex = -1
        var audioFormat: MediaFormat? = null
        val supportedAudioMimes =
          setOf("audio/mp4a-latm", "audio/3gpp", "audio/amr-wb", "audio/mpeg")
        try {
          audioExtractor.setDataSource(context, inputUri, null)
          for (i in 0 until audioExtractor.trackCount) {
            val f = audioExtractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME)?.lowercase() ?: ""
            if (mime in supportedAudioMimes) {
              audioExtractor.selectTrack(i)
              val probeBuf = ByteBuffer.allocate(64 * 1024)
              val probeSize = audioExtractor.readSampleData(probeBuf, 0)
              if (probeSize > 0 && audioExtractor.sampleTime >= 0L) {
                audioTrackIndex = i
                audioFormat = f
                audioExtractor.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                break
              }
              audioExtractor.unselectTrack(i)
            }
          }
        } catch (_: Exception) {
          audioTrackIndex = -1
          audioFormat = null
        }

        val hasAudio = audioTrackIndex >= 0 && audioFormat != null
        var muxerVideoTrack = -1
        var lastVideoPtsUs = -1L
        val bufferInfo = MediaCodec.BufferInfo()

        val workBitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val workCanvas = Canvas(workBitmap)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val argbPixels = IntArray(outW * outH)
        val yuvBuffer = ByteArray(outW * outH * 3 / 2)

        // For SMART_LOGO mode, analyze 6 frames across the clip to isolate the exact static watermark strokes
        val precomputedMasks: Map<String, ByteArray>? =
          if (mode == RemovalMode.SMART_LOGO && validRegions.isNotEmpty()) {
            onProgress(0.05f, "正在多帧分析静态水印轮廓...")
            val sampleCount = min(6, totalFrames)
            val sampledFrames = ArrayList<IntArray>(sampleCount)
            for (s in 0 until sampleCount) {
              coroutineContext.ensureActive()
              val sMs =
                if (sampleCount == 1) rangeStart
                else rangeStart + ((rangeEnd - rangeStart) * s) / (sampleCount - 1)
              val raw =
                retriever.getFrameAtTime(sMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                  ?: continue
              workCanvas.drawBitmap(raw, Rect(0, 0, raw.width, raw.height), Rect(0, 0, outW, outH), paint)
              raw.recycle()
              val buf = IntArray(outW * outH)
              workBitmap.getPixels(buf, 0, outW, 0, 0, outW, outH)
              sampledFrames.add(buf)
            }
            if (sampledFrames.isNotEmpty()) {
              buildMap {
                validRegions.forEach { r ->
                  val x0 = (r.left * outW).toInt().coerceIn(0, outW - 1)
                  val y0 = (r.top * outH).toInt().coerceIn(0, outH - 1)
                  val x1 = (r.right * outW).toInt().coerceIn(x0 + 1, outW)
                  val y1 = (r.bottom * outH).toInt().coerceIn(y0 + 1, outH)
                  put(
                    r.id,
                    CornerWatermarkDetector.buildTemporalStrokeMaskForRect(
                      framePixelsList = sampledFrames,
                      w = outW,
                      x0 = x0,
                      y0 = y0,
                      x1 = x1,
                      y1 = y1,
                      dilateRadius = max(3, min(outW, outH) / 220),
                    ),
                  )
                }
              }
            } else {
              null
            }
          } else {
            null
          }

        fun drainEncoder(endOfStream: Boolean) {
          var eosQueued = !endOfStream
          var tryAgainCount = 0

          while (true) {
            if (!eosQueued) {
              val inIdx = activeEncoder.dequeueInputBuffer(TIMEOUT_US)
              if (inIdx >= 0) {
                activeEncoder.queueInputBuffer(
                  inIdx,
                  0,
                  0,
                  max(lastVideoPtsUs + 1_000L, (totalFrames * 1_000_000L) / fps),
                  MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                )
                eosQueued = true
              }
            }

            val outIdx = activeEncoder.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
            when {
              outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                if (!endOfStream) break
                tryAgainCount++
                if (tryAgainCount > 80) break
              }
              outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                tryAgainCount = 0
                if (!muxerStarted) {
                  muxerVideoTrack = activeMuxer.addTrack(activeEncoder.outputFormat)
                  if (hasAudio && audioFormat != null) {
                    val maybeAudio = runCatching { activeMuxer.addTrack(audioFormat) }.getOrDefault(-1)
                    if (maybeAudio >= 0) muxerAudioTrack = maybeAudio
                  }
                  activeMuxer.start()
                  muxerStarted = true
                }
              }
              outIdx >= 0 -> {
                tryAgainCount = 0
                val encodedData = activeEncoder.getOutputBuffer(outIdx)
                if (encodedData != null && bufferInfo.size > 0 && muxerStarted) {
                  if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    encodedData.position(bufferInfo.offset)
                    encodedData.limit(bufferInfo.offset + bufferInfo.size)
                    val safePts =
                      if (bufferInfo.presentationTimeUs <= lastVideoPtsUs) lastVideoPtsUs + 1_000L
                      else bufferInfo.presentationTimeUs
                    bufferInfo.presentationTimeUs = safePts
                    lastVideoPtsUs = safePts
                    activeMuxer.writeSampleData(muxerVideoTrack, encodedData, bufferInfo)
                    videoSamplesWritten++
                  }
                }
                activeEncoder.releaseOutputBuffer(outIdx, false)
                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                  break
                }
              }
            }
          }
        }

        // Encode frames deterministically
        for (i in 0 until totalFrames) {
          coroutineContext.ensureActive()
          val timeMs = (i * 1000L) / fps
          val ptsUs = (i * 1_000_000L) / fps
          val rawFrame =
            retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
              ?: retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)

          if (rawFrame != null) {
            val srcRect =
              if (mode == RemovalMode.CROP) {
                Rect(
                  (clampedCrop.left * rawFrame.width).roundToInt().coerceIn(0, rawFrame.width - 2),
                  (clampedCrop.top * rawFrame.height).roundToInt().coerceIn(0, rawFrame.height - 2),
                  (clampedCrop.right * rawFrame.width).roundToInt().coerceIn(2, rawFrame.width),
                  (clampedCrop.bottom * rawFrame.height).roundToInt().coerceIn(2, rawFrame.height),
                )
              } else {
                Rect(0, 0, rawFrame.width, rawFrame.height)
              }
            workCanvas.drawBitmap(rawFrame, srcRect, Rect(0, 0, outW, outH), paint)
            rawFrame.recycle()
          }

          if (
            mode != RemovalMode.CROP &&
              validRegions.isNotEmpty() &&
              timeMs in rangeStart..rangeEnd
          ) {
            ImageInpainter.processVideoFrameInPlace(
              frame = workBitmap,
              regions = validRegions,
              mode = mode,
              scratchPixels = argbPixels,
              precomputedMasks = precomputedMasks,
            )
          }

          workBitmap.getPixels(argbPixels, 0, outW, 0, 0, outW, outH)
          encodeArgbToYuv420(
            argbPixels,
            outW,
            outH,
            yuvBuffer,
            semiPlanar = codecChoice.isSemiPlanar,
          )

          var inputIndex = -1
          var retries = 0
          while (inputIndex < 0 && retries < 40) {
            drainEncoder(false)
            inputIndex = activeEncoder.dequeueInputBuffer(TIMEOUT_US)
            retries++
          }
          if (inputIndex >= 0) {
            val inBuf: ByteBuffer = activeEncoder.getInputBuffer(inputIndex) ?: continue
            inBuf.clear()
            val copyLen = min(inBuf.capacity(), yuvBuffer.size)
            inBuf.put(yuvBuffer, 0, copyLen)
            activeEncoder.queueInputBuffer(inputIndex, 0, copyLen, ptsUs, 0)
          }

          drainEncoder(false)
          val progress = (i + 1).toFloat() / totalFrames.toFloat() * 0.9f
          onProgress(progress, "正在处理第 ${i + 1} / $totalFrames 帧")
        }

        drainEncoder(true)
        workBitmap.recycle()

        // Copy original audio track verbatim if added and started
        if (muxerStarted && muxerAudioTrack >= 0) {
          onProgress(0.94f, "正在合成原始音轨...")
          val audioBuf = ByteBuffer.allocate(256 * 1024)
          val audioInfo = MediaCodec.BufferInfo()
          var lastAudioPtsUs = -1L
          while (true) {
            coroutineContext.ensureActive()
            audioInfo.offset = 0
            audioInfo.size = audioExtractor.readSampleData(audioBuf, 0)
            if (audioInfo.size < 0) break
            val rawPts = audioExtractor.sampleTime
            if (rawPts >= 0L) {
              val safePts = if (rawPts <= lastAudioPtsUs) lastAudioPtsUs + 1L else rawPts
              lastAudioPtsUs = safePts
              audioInfo.presentationTimeUs = safePts
              audioInfo.flags =
                if ((audioExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                  MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                  0
                }
              activeMuxer.writeSampleData(muxerAudioTrack, audioBuf, audioInfo)
              audioSamplesWritten++
            }
            if (!audioExtractor.advance()) break
          }
        }
        runCatching { audioExtractor.release() }

        // Stop muxer safely only if started and video track received real frames
        val canStopMuxer =
          muxerStarted && videoSamplesWritten > 0 && (muxerAudioTrack < 0 || audioSamplesWritten > 0)
        muxerStarted = false
        if (canStopMuxer) {
          runCatching { activeMuxer.stop() }
        }
        runCatching { activeMuxer.release() }
        muxer = null

        runCatching { activeEncoder.stop() }
        runCatching { activeEncoder.release() }
        encoder = null

        if (videoSamplesWritten == 0) {
          tempOutput.delete()
          return@withContext Result.failure(IllegalStateException("视频编码未输出有效画面，请重试"))
        }

        if (outputFile.exists()) outputFile.delete()
        val moved = tempOutput.renameTo(outputFile)
        if (!moved) {
          tempOutput.copyTo(outputFile, overwrite = true)
          tempOutput.delete()
        }

        onProgress(1f, "视频导出完成")
        Result.success(outputFile)
      } catch (e: Exception) {
        tempOutput.delete()
        Result.failure(e)
      } finally {
        runCatching { retriever.release() }
        runCatching { audioExtractor.release() }
        runCatching {
          encoder?.stop()
          encoder?.release()
        }
        runCatching {
          if (
            muxerStarted &&
              videoSamplesWritten > 0 &&
              (muxerAudioTrack < 0 || audioSamplesWritten > 0)
          ) {
            muxerStarted = false
            muxer?.stop()
          }
          muxer?.release()
        }
      }
    }

  internal data class EncoderChoice(
    val codecName: String,
    val colorFormat: Int,
    val isSemiPlanar: Boolean,
  )

  internal fun selectAvcEncoderAndColorFormat(): EncoderChoice? {
    val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
    for (info in codecList.codecInfos) {
      if (!info.isEncoder) continue
      if (info.supportedTypes.none { it.equals(MIME_AVC, ignoreCase = true) }) continue
      val caps = runCatching { info.getCapabilitiesForType(MIME_AVC) }.getOrNull() ?: continue
      val formats = caps.colorFormats
      // Prefer explicit NV12 (SemiPlanar) or I420 (Planar) for deterministic byte layout
      when {
        formats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar) ->
          return EncoderChoice(
            codecName = info.name,
            colorFormat = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
            isSemiPlanar = true,
          )
        formats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar) ->
          return EncoderChoice(
            codecName = info.name,
            colorFormat = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar,
            isSemiPlanar = false,
          )
      }
    }
    return null
  }

  internal fun encodeArgbToYuv420(
    argb: IntArray,
    width: Int,
    height: Int,
    out: ByteArray,
    semiPlanar: Boolean,
  ) {
    val frameSize = width * height
    var yIndex = 0
    var uvIndex = frameSize
    val chromaSize = frameSize / 4
    var uIndex = frameSize
    var vIndex = frameSize + chromaSize

    var index = 0
    for (j in 0 until height) {
      for (i in 0 until width) {
        val px = argb[index]
        val r = (px shr 16) and 0xFF
        val g = (px shr 8) and 0xFF
        val b = px and 0xFF

        val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
        out[yIndex++] = y.coerceIn(16, 235).toByte()

        if ((j and 1) == 0 && (i and 1) == 0) {
          val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
          val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
          val ub = u.coerceIn(16, 240).toByte()
          val vb = v.coerceIn(16, 240).toByte()
          if (semiPlanar) {
            if (uvIndex + 1 < out.size) {
              out[uvIndex++] = ub
              out[uvIndex++] = vb
            }
          } else {
            if (uIndex < frameSize + chromaSize) out[uIndex++] = ub
            if (vIndex < out.size) out[vIndex++] = vb
          }
        }
        index++
      }
    }
  }

  internal fun estimateBitrate(width: Int, height: Int, fps: Int): Int {
    val pixelsPerSec = width.toLong() * height.toLong() * fps.toLong()
    return (pixelsPerSec * 0.14).toInt().coerceIn(800_000, 6_000_000)
  }

  private fun scaleDownIfNeeded(src: Bitmap, maxSide: Int): Bitmap {
    val m = max(src.width, src.height)
    if (m <= maxSide) return src
    val ratio = maxSide.toFloat() / m
    val nw = (src.width * ratio).roundToInt().coerceAtLeast(1)
    val nh = (src.height * ratio).roundToInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(src, nw, nh, true)
  }
}
