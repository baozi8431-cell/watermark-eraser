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
    maxDimension: Int = 1280,
    unblendParams: AlphaUnblender.UnblendParams = AlphaUnblender.UnblendParams(),
    onProgress: (Float, String) -> Unit,
  ): Result<File> =
    withContext(Dispatchers.Default) {
      val meta =
        readMetadata(context, inputUri)
          ?: return@withContext Result.failure(IllegalStateException("无法读取视频信息"))

      val clampedCrop = crop.normalized()
      val srcW = meta.width.coerceAtLeast(16)
      val srcH = meta.height.coerceAtLeast(16)

      // Determine output resolution (16px aligned for universal hardware/emulator H.264 compatibility)
      val cropW = if (mode == RemovalMode.CROP) (srcW * clampedCrop.width).roundToInt() else srcW
      val cropH = if (mode == RemovalMode.CROP) (srcH * clampedCrop.height).roundToInt() else srcH
      val scale = min(1f, maxDimension.toFloat() / max(cropW, cropH).coerceAtLeast(1))
      val maxAligned = (maxDimension / 16) * 16
      val outW = (((cropW * scale).roundToInt() / 16) * 16).coerceIn(160, maxAligned.coerceAtLeast(160))
      val outH = (((cropH * scale).roundToInt() / 16) * 16).coerceIn(160, maxAligned.coerceAtLeast(160))

      val fps = targetFps.coerceIn(12, 30)
      val durationMs = meta.durationMs.coerceAtLeast(200L)
      val totalFrames = max(2, ((durationMs * fps) / 1000L).toInt())
      val rangeStart = startMs.coerceIn(0L, durationMs)
      val rangeEnd = endMs.coerceIn(rangeStart, durationMs)
      val validRegions = regions.map { it.normalized() }.filter { it.isValid() }

      val retriever = MediaMetadataRetriever()
      var encoder: MediaCodec? = null
      var encoderReleased = false
      var muxer: MediaMuxer? = null
      var muxerStarted = false
      var muxerStopped = false
      var muxerReleased = false
      var muxerVideoTrack = -1
      var muxerAudioTrack = -1
      var videoSamplesWritten = 0
      var audioSamplesWritten = 0
      var lastVideoPtsUs = -1L
      var lastAudioPtsUs = -1L
      var pendingFirstAudioBytes: ByteArray? = null
      var pendingFirstAudioPtsUs = -1L
      var pendingFirstAudioFlags = 0
      var audioDrainDone = true
      val audioExtractor = MediaExtractor()
      var audioExtractorReleased = false
      val tempOutput = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}_tmp.mp4")

      fun safeStopAndReleaseMuxer() {
        val active = muxer ?: return
        if (muxerStarted && !muxerStopped) {
          muxerStopped = true
          // Only stop when every added track received at least one valid sample
          val allTracksPopulated =
            videoSamplesWritten > 0 && (muxerAudioTrack < 0 || audioSamplesWritten > 0)
          if (allTracksPopulated) {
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

        // Probe optional original audio track and pre-read its FIRST valid sample BEFORE adding to MediaMuxer
        var audioFormat: MediaFormat? = null
        val supportedAudioMimes =
          setOf("audio/mp4a-latm", "audio/3gpp", "audio/amr-wb", "audio/mpeg")
        try {
          audioExtractor.setDataSource(context, inputUri, null)
          for (i in 0 until audioExtractor.trackCount) {
            val f = audioExtractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME)?.lowercase() ?: ""
            if (mime !in supportedAudioMimes) continue
            val sampleRate =
              if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 0
            val channels =
              if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 0
            val hasValidCsd =
              mime != "audio/mp4a-latm" || (f.containsKey("csd-0") && (f.getByteBuffer("csd-0")?.remaining() ?: 0) > 0)
            if (sampleRate <= 0 || channels <= 0 || !hasValidCsd) continue

            audioExtractor.selectTrack(i)
            val probeBuf = ByteBuffer.allocate(256 * 1024)
            val probeSize = audioExtractor.readSampleData(probeBuf, 0)
            val probePts = audioExtractor.sampleTime
            if (probeSize > 0 && probePts >= 0L) {
              val copy = ByteArray(probeSize)
              probeBuf.position(0)
              probeBuf.limit(probeSize)
              probeBuf.get(copy)
              pendingFirstAudioBytes = copy
              pendingFirstAudioPtsUs = probePts
              pendingFirstAudioFlags =
                if ((audioExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                  MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                  0
                }
              audioFormat = f
              audioDrainDone = !audioExtractor.advance()
              break
            }
            audioExtractor.unselectTrack(i)
          }
        } catch (_: Exception) {
          audioFormat = null
          pendingFirstAudioBytes = null
          audioDrainDone = true
        }

        val bufferInfo = MediaCodec.BufferInfo()
        val audioBuf = ByteBuffer.allocate(256 * 1024)
        val audioInfo = MediaCodec.BufferInfo()
        var encoderOutputFormat: MediaFormat? = null

        val workBitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val workCanvas = Canvas(workBitmap)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val argbPixels = IntArray(outW * outH)
        val yuvBuffer = ByteArray(outW * outH * 3 / 2)

        // Sample frames across clip to solve exact static alpha matte (TRUE_UNBLEND) or stroke mask (SMART_LOGO)
        val sampledFrames: List<IntArray> =
          if ((mode == RemovalMode.TRUE_UNBLEND || mode == RemovalMode.SMART_LOGO) && validRegions.isNotEmpty()) {
            onProgress(0.05f, if (mode == RemovalMode.TRUE_UNBLEND) "正在多帧反推水印透明度..." else "正在多帧分析静态水印轮廓...")
            val sampleCount = min(8, totalFrames)
            val list = ArrayList<IntArray>(sampleCount)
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
              list.add(buf)
            }
            list
          } else {
            emptyList()
          }

        val precomputedMattes: Map<String, AlphaUnblender.RegionAlphaMatte>? =
          if (mode == RemovalMode.TRUE_UNBLEND && sampledFrames.isNotEmpty()) {
            buildMap {
              validRegions.forEach { r ->
                put(
                  r.id,
                  AlphaUnblender.estimateTemporalVideoMatte(
                    framePixelsList = sampledFrames,
                    w = outW,
                    h = outH,
                    region = r,
                    tone = unblendParams.tone,
                  ),
                )
              }
            }
          } else {
            null
          }

        val precomputedMasks: Map<String, ByteArray>? =
          if (mode == RemovalMode.SMART_LOGO && sampledFrames.isNotEmpty()) {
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

        fun ensureMuxerStartedForFirstSample(
          firstVideoData: ByteBuffer,
          firstVideoInfo: MediaCodec.BufferInfo,
        ): Boolean {
          if (muxerStarted) return true
          val vFormat = encoderOutputFormat ?: runCatching { activeEncoder.outputFormat }.getOrNull() ?: return false
          return try {
            val m = MediaMuxer(tempOutput.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            val vTrack = m.addTrack(vFormat)
            var aTrack = -1
            val af = audioFormat
            val firstAudio = pendingFirstAudioBytes
            if (af != null && firstAudio != null && firstAudio.isNotEmpty() && pendingFirstAudioPtsUs >= 0L) {
              aTrack = runCatching { m.addTrack(af) }.getOrDefault(-1)
            }
            m.start()
            muxerVideoTrack = vTrack
            muxerAudioTrack = aTrack
            muxerStarted = true

            // Immediately commit first real video sample and first pre-read audio sample
            m.writeSampleData(vTrack, firstVideoData, firstVideoInfo)
            videoSamplesWritten++
            lastVideoPtsUs = firstVideoInfo.presentationTimeUs

            if (aTrack >= 0 && firstAudio != null) {
              audioInfo.set(0, firstAudio.size, pendingFirstAudioPtsUs, pendingFirstAudioFlags)
              audioBuf.clear()
              audioBuf.put(firstAudio)
              audioBuf.flip()
              m.writeSampleData(aTrack, audioBuf, audioInfo)
              audioSamplesWritten++
              lastAudioPtsUs = pendingFirstAudioPtsUs
              pendingFirstAudioBytes = null
            }
            true
          } catch (_: Exception) {
            safeStopAndReleaseMuxer()
            false
          }
        }

        fun pumpAudioUpTo(limitPtsUs: Long) {
          val m = muxer ?: return
          if (!muxerStarted || muxerAudioTrack < 0 || audioDrainDone) return
          while (!audioDrainDone) {
            val rawPts = audioExtractor.sampleTime
            if (rawPts < 0L) {
              if (!audioExtractor.advance()) audioDrainDone = true
              continue
            }
            if (rawPts > limitPtsUs) break
            audioBuf.clear()
            val sz = audioExtractor.readSampleData(audioBuf, 0)
            if (sz < 0) {
              audioDrainDone = true
              break
            }
            if (sz > 0) {
              val safePts = if (rawPts <= lastAudioPtsUs) lastAudioPtsUs + 1L else rawPts
              val flags =
                if ((audioExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                  MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                  0
                }
              audioInfo.set(0, sz, safePts, flags)
              audioBuf.position(0)
              audioBuf.limit(sz)
              m.writeSampleData(muxerAudioTrack, audioBuf, audioInfo)
              audioSamplesWritten++
              lastAudioPtsUs = safePts
            }
            if (!audioExtractor.advance()) {
              audioDrainDone = true
              break
            }
          }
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
                if (tryAgainCount > 150) break
              }
              outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                tryAgainCount = 0
                encoderOutputFormat = activeEncoder.outputFormat
              }
              outIdx >= 0 -> {
                tryAgainCount = 0
                val encodedData = activeEncoder.getOutputBuffer(outIdx)
                val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                if (encodedData != null && bufferInfo.size > 0 && !isConfig) {
                  encodedData.position(bufferInfo.offset)
                  encodedData.limit(bufferInfo.offset + bufferInfo.size)
                  val safePts =
                    if (bufferInfo.presentationTimeUs <= lastVideoPtsUs) lastVideoPtsUs + 1_000L
                    else bufferInfo.presentationTimeUs
                  val cleanFlags =
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) {
                      MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                      0
                    }
                  val sampleInfo = MediaCodec.BufferInfo().apply {
                    set(bufferInfo.offset, bufferInfo.size, safePts, cleanFlags)
                  }

                  if (!muxerStarted) {
                    if (encoderOutputFormat == null) {
                      encoderOutputFormat = runCatching { activeEncoder.outputFormat }.getOrNull()
                    }
                    ensureMuxerStartedForFirstSample(encodedData, sampleInfo)
                  } else {
                    val m = muxer
                    if (m != null && muxerVideoTrack >= 0) {
                      lastVideoPtsUs = safePts
                      m.writeSampleData(muxerVideoTrack, encodedData, sampleInfo)
                      videoSamplesWritten++
                      pumpAudioUpTo(safePts)
                    }
                  }
                }
                activeEncoder.releaseOutputBuffer(outIdx, false)
                if (isEos) {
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
              precomputedMattes = precomputedMattes,
              unblendParams = unblendParams,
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

        // Flush any remaining original audio packets past the last video timestamp
        if (muxerStarted && muxerAudioTrack >= 0 && !audioDrainDone) {
          onProgress(0.95f, "正在合成原始音轨...")
          pumpAudioUpTo(Long.MAX_VALUE)
        }
        if (!audioExtractorReleased) {
          audioExtractorReleased = true
          runCatching { audioExtractor.release() }
        }

        safeStopAndReleaseMuxer()

        if (!encoderReleased) {
          encoderReleased = true
          runCatching { activeEncoder.stop() }
          runCatching { activeEncoder.release() }
          encoder = null
        }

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
        if (!audioExtractorReleased) {
          audioExtractorReleased = true
          runCatching { audioExtractor.release() }
        }
        if (!encoderReleased) {
          encoderReleased = true
          runCatching { encoder?.stop() }
          runCatching { encoder?.release() }
          encoder = null
        }
        safeStopAndReleaseMuxer()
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
      if (android.os.Build.VERSION.SDK_INT >= 29 && info.isAlias) continue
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
