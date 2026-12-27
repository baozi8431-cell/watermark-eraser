package com.example.processing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.example.model.BrushStroke
import com.example.model.NormalizedRegion
import com.example.model.RemovalMode
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure on-device watermark removal engine for bitmaps.
 *
 * Implements:
 * - Multi-scale iterative boundary diffusion inpainting (smooth color/lighting reconstruction
 *   without flat gray patches or sharp seam artifacts)
 * - Feathered separable box blur (soft Gaussian approximation)
 * - Clean pixelate mosaic
 * - Exact normalized cropping
 */
object ImageInpainter {

  suspend fun processImage(
    source: Bitmap,
    strokes: List<BrushStroke>,
    regions: List<NormalizedRegion>,
    crop: NormalizedRegion,
    mode: RemovalMode,
    unblendParams: AlphaUnblender.UnblendParams = AlphaUnblender.UnblendParams(),
    onProgress: (Float) -> Unit = {},
  ): Bitmap {
    coroutineContext.ensureActive()
    onProgress(0.08f)

    if (mode == RemovalMode.CROP) {
      val cropped = applyCrop(source, crop)
      onProgress(1f)
      return cropped
    }

    val width = source.width
    val height = source.height
    if (mode == RemovalMode.TRUE_UNBLEND && regions.isNotEmpty() && strokes.isEmpty()) {
      val pixels = IntArray(width * height)
      source.getPixels(pixels, 0, width, 0, 0, width, height)
      regions.forEachIndexed { idx, region ->
        coroutineContext.ensureActive()
        AlphaUnblender.unblendRegionInPlace(pixels, width, height, region, unblendParams)
        onProgress(0.25f + ((idx + 1f) / regions.size) * 0.68f)
      }
      val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
      bmp.setPixels(pixels, 0, width, 0, 0, width, height)
      val finalBmp =
        if (crop.left > 0.005f || crop.top > 0.005f || crop.right < 0.995f || crop.bottom < 0.995f) {
          val c = applyCrop(bmp, crop)
          if (c !== bmp) bmp.recycle()
          c
        } else {
          bmp
        }
      onProgress(1f)
      return finalBmp
    }

    if (mode == RemovalMode.SMART_LOGO && regions.isNotEmpty() && strokes.isEmpty()) {
      val pixels = IntArray(width * height)
      source.getPixels(pixels, 0, width, 0, 0, width, height)
      val out = pixels.copyOf()
      regions.forEachIndexed { idx, region ->
        coroutineContext.ensureActive()
        val r = region.normalized()
        if (!r.isValid()) return@forEachIndexed
        val x0 = (r.left * width).toInt().coerceIn(0, width - 2)
        val y0 = (r.top * height).toInt().coerceIn(0, height - 2)
        val x1 = (r.right * width).toInt().coerceIn(x0 + 2, width)
        val y1 = (r.bottom * height).toInt().coerceIn(y0 + 2, height)
        val strokeMask =
          CornerWatermarkDetector.buildStrokeMaskForRect(
            pixels = pixels,
            w = width,
            h = height,
            x0 = x0,
            y0 = y0,
            x1 = x1,
            y1 = y1,
            dilateRadius = max(3, min(width, height) / 260),
          )
        inpaintMaskedRect(out, width, height, x0, y0, x1, y1, strokeMask, smoothPasses = 20)
        onProgress(0.2f + ((idx + 1f) / regions.size) * 0.72f)
      }
      val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
      bmp.setPixels(out, 0, width, 0, 0, width, height)
      val finalBmp =
        if (crop.left > 0.005f || crop.top > 0.005f || crop.right < 0.995f || crop.bottom < 0.995f) {
          val c = applyCrop(bmp, crop)
          if (c !== bmp) bmp.recycle()
          c
        } else {
          bmp
        }
      onProgress(1f)
      return finalBmp
    }

    val mask = buildMask(width, height, strokes, regions)

    var hasMaskPixels = false
    for (i in mask.indices) {
      if (mask[i] != 0.toByte()) {
        hasMaskPixels = true
        break
      }
    }

    val processed =
      if (!hasMaskPixels) {
        source.copy(Bitmap.Config.ARGB_8888, true)
      } else {
        when (mode) {
          RemovalMode.TRUE_UNBLEND,
          RemovalMode.SMART_LOGO,
          RemovalMode.SMART_INPAINT -> inpaintSmart(source, mask, onProgress)
          RemovalMode.SOFT_BLUR -> applyFeatheredBlur(source, mask, onProgress)
          RemovalMode.MOSAIC -> applyMosaic(source, mask, onProgress)
          RemovalMode.CROP -> source.copy(Bitmap.Config.ARGB_8888, true)
        }
      }

    onProgress(0.95f)
    val finalBitmap =
      if (crop.left > 0.005f || crop.top > 0.005f || crop.right < 0.995f || crop.bottom < 0.995f) {
        val c = applyCrop(processed, crop)
        if (c !== processed) processed.recycle()
        c
      } else {
        processed
      }

    onProgress(1f)
    return finalBitmap
  }

  /** Fast synchronous region removal optimized for per-frame video processing. */
  fun processVideoFrameInPlace(
    frame: Bitmap,
    regions: List<NormalizedRegion>,
    mode: RemovalMode,
    scratchPixels: IntArray? = null,
    precomputedMasks: Map<String, ByteArray>? = null,
    precomputedMattes: Map<String, AlphaUnblender.RegionAlphaMatte>? = null,
    unblendParams: AlphaUnblender.UnblendParams = AlphaUnblender.UnblendParams(),
  ) {
    val w = frame.width
    val h = frame.height
    val total = w * h
    val pixels =
      if (scratchPixels != null && scratchPixels.size >= total) scratchPixels else IntArray(total)
    frame.getPixels(pixels, 0, w, 0, 0, w, h)

    for (region in regions) {
      val r = region.normalized()
      val x0 = (r.left * w).toInt().coerceIn(0, w - 1)
      val y0 = (r.top * h).toInt().coerceIn(0, h - 1)
      val x1 = (r.right * w).toInt().coerceIn(x0 + 1, w)
      val y1 = (r.bottom * h).toInt().coerceIn(y0 + 1, h)
      when (mode) {
        RemovalMode.TRUE_UNBLEND -> {
          AlphaUnblender.unblendRegionInPlace(
            pixels = pixels,
            w = w,
            h = h,
            region = r,
            params = unblendParams,
            precomputedMatte = precomputedMattes?.get(region.id),
          )
        }
        RemovalMode.SMART_LOGO -> {
          val mask =
            precomputedMasks?.get(region.id)?.takeIf { it.size == (x1 - x0) * (y1 - y0) }
              ?: CornerWatermarkDetector.buildStrokeMaskForRect(
                pixels = pixels,
                w = w,
                h = h,
                x0 = x0,
                y0 = y0,
                x1 = x1,
                y1 = y1,
                dilateRadius = 3,
              )
          inpaintMaskedRect(pixels, w, h, x0, y0, x1, y1, mask, smoothPasses = 14)
        }
        RemovalMode.SMART_INPAINT -> inpaintRectFast(pixels, w, h, x0, y0, x1, y1)
        RemovalMode.SOFT_BLUR -> blurRectFeathered(pixels, w, h, x0, y0, x1, y1, radius = max(6, min(x1 - x0, y1 - y0) / 6))
        RemovalMode.MOSAIC -> mosaicRect(pixels, w, h, x0, y0, x1, y1, blockSize = max(8, min(x1 - x0, y1 - y0) / 5))
        RemovalMode.CROP -> Unit
      }
    }

    frame.setPixels(pixels, 0, w, 0, 0, w, h)
  }

  /**
   * Onion-peel inward fill + harmonic SOR smoothing restricted strictly to masked stroke pixels
   * inside [x0..x1, y0..y1], keeping unmasked real background artwork razor sharp.
   */
  internal fun inpaintMaskedRect(
    pixels: IntArray,
    w: Int,
    h: Int,
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
    localMask: ByteArray,
    smoothPasses: Int = 16,
  ) {
    val rw = x1 - x0
    val rh = y1 - y0
    val pad = 4
    val bx0 = max(0, x0 - pad)
    val by0 = max(0, y0 - pad)
    val bx1 = min(w, x1 + pad)
    val by1 = min(h, y1 + pad)
    val bw = bx1 - bx0
    val bh = by1 - by0

    val work = IntArray(bw * bh)
    val mask = ByteArray(bw * bh)
    for (y in 0 until bh) {
      val srcRow = (by0 + y) * w + bx0
      System.arraycopy(pixels, srcRow, work, y * bw, bw)
    }
    for (y in 0 until rh) {
      val dstOffset = (y0 + y - by0) * bw + (x0 - bx0)
      System.arraycopy(localMask, y * rw, mask, dstOffset, rw)
    }

    val solved = solveLevel(work, mask, bw, bh, initFromCoarse = false, smoothPasses = smoothPasses)
    for (y in 0 until rh) {
      val dstRow = (y0 + y) * w + x0
      val srcRow = (y0 + y - by0) * bw + (x0 - bx0)
      for (x in 0 until rw) {
        if (localMask[y * rw + x] != 0.toByte()) {
          pixels[dstRow + x] = solved[srcRow + x]
        }
      }
    }
  }

  fun applyCrop(source: Bitmap, crop: NormalizedRegion): Bitmap {
    val c = crop.normalized()
    val x = (c.left * source.width).roundToInt().coerceIn(0, source.width - 2)
    val y = (c.top * source.height).roundToInt().coerceIn(0, source.height - 2)
    val w = ((c.right - c.left) * source.width).roundToInt().coerceIn(2, source.width - x)
    val h = ((c.bottom - c.top) * source.height).roundToInt().coerceIn(2, source.height - y)
    return Bitmap.createBitmap(source, x, y, w, h)
  }

  private fun buildMask(
    width: Int,
    height: Int,
    strokes: List<BrushStroke>,
    regions: List<NormalizedRegion>,
  ): ByteArray {
    val maskBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
    val canvas = Canvas(maskBitmap)
    val minDim = min(width, height).toFloat()

    val drawPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
      }
    val fillPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
      }
    val erasePaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
      }
    val eraseFillPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        style = Paint.Style.FILL
      }

    // Draw rectangle regions first
    for (region in regions) {
      val r = region.normalized()
      if (!r.isValid()) continue
      canvas.drawRect(r.left * width, r.top * height, r.right * width, r.bottom * height, fillPaint)
    }

    // Draw brush and eraser strokes in chronological order
    for (stroke in strokes) {
      if (stroke.points.isEmpty()) continue
      val strokeWidth = (stroke.radiusNormalized * minDim * 2f).coerceAtLeast(4f)
      if (stroke.points.size == 1) {
        val p = stroke.points.first()
        canvas.drawCircle(
          p.x * width,
          p.y * height,
          strokeWidth * 0.5f,
          if (stroke.isEraser) eraseFillPaint else fillPaint,
        )
      } else {
        val path = Path()
        val first = stroke.points.first()
        path.moveTo(first.x * width, first.y * height)
        for (i in 1 until stroke.points.size) {
          val prev = stroke.points[i - 1]
          val curr = stroke.points[i]
          val midX = ((prev.x + curr.x) * 0.5f) * width
          val midY = ((prev.y + curr.y) * 0.5f) * height
          path.quadTo(prev.x * width, prev.y * height, midX, midY)
        }
        val last = stroke.points.last()
        path.lineTo(last.x * width, last.y * height)
        val p = if (stroke.isEraser) erasePaint else drawPaint
        p.strokeWidth = strokeWidth
        canvas.drawPath(path, p)
      }
    }

    val pixels = IntArray(width * height)
    // Copy ALPHA_8 via ARGB_8888 to reliably read alpha across all Android versions
    val argb = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val argbCanvas = Canvas(argb)
    argbCanvas.drawBitmap(maskBitmap, 0f, 0f, null)
    argb.getPixels(pixels, 0, width, 0, 0, width, height)
    maskBitmap.recycle()
    argb.recycle()

    val mask = ByteArray(width * height)
    for (i in pixels.indices) {
      if ((pixels[i] ushr 24) > 20) {
        mask[i] = 1
      }
    }
    return dilateMask(mask, width, height, radius = 2)
  }

  private fun dilateMask(src: ByteArray, w: Int, h: Int, radius: Int): ByteArray {
    if (radius <= 0) return src
    val temp = ByteArray(w * h)
    val out = ByteArray(w * h)
    for (y in 0 until h) {
      val row = y * w
      for (x in 0 until w) {
        var found = false
        val sx = max(0, x - radius)
        val ex = min(w - 1, x + radius)
        for (xx in sx..ex) {
          if (src[row + xx] != 0.toByte()) {
            found = true
            break
          }
        }
        if (found) temp[row + x] = 1
      }
    }
    for (y in 0 until h) {
      val sy = max(0, y - radius)
      val ey = min(h - 1, y + radius)
      for (x in 0 until w) {
        var found = false
        for (yy in sy..ey) {
          if (temp[yy * w + x] != 0.toByte()) {
            found = true
            break
          }
        }
        if (found) out[y * w + x] = 1
      }
    }
    return out
  }

  /**
   * Multi-scale pyramidal diffusion inpainting:
   * Solves coarse structure on a downsampled grid, upsamples to initialize the interior,
   * then performs onion-peel boundary fill and iterative harmonic smoothing.
   */
  private suspend fun inpaintSmart(
    source: Bitmap,
    fullMask: ByteArray,
    onProgress: (Float) -> Unit,
  ): Bitmap {
    val w = source.width
    val h = source.height
    val pixels = IntArray(w * h)
    source.getPixels(pixels, 0, w, 0, 0, w, h)

    // Bounding box of the masked area so we only iterate where needed
    var minX = w
    var minY = h
    var maxX = 0
    var maxY = 0
    for (y in 0 until h) {
      val row = y * w
      for (x in 0 until w) {
        if (fullMask[row + x] != 0.toByte()) {
          if (x < minX) minX = x
          if (x > maxX) maxX = x
          if (y < minY) minY = y
          if (y > maxY) maxY = y
        }
      }
    }
    if (minX > maxX || minY > maxY) {
      return source.copy(Bitmap.Config.ARGB_8888, true)
    }

    val pad = max(24, max(maxX - minX, maxY - minY) / 3)
    val bx0 = max(0, minX - pad)
    val by0 = max(0, minY - pad)
    val bx1 = min(w - 1, maxX + pad)
    val by1 = min(h - 1, maxY + pad)
    val bw = bx1 - bx0 + 1
    val bh = by1 - by0 + 1

    val cropPixels = IntArray(bw * bh)
    val cropMask = ByteArray(bw * bh)
    for (y in 0 until bh) {
      val srcRow = (by0 + y) * w + bx0
      val dstRow = y * bw
      System.arraycopy(pixels, srcRow, cropPixels, dstRow, bw)
      System.arraycopy(fullMask, srcRow, cropMask, dstRow, bw)
    }

    coroutineContext.ensureActive()
    onProgress(0.22f)

    val solved = solvePyramid(cropPixels, cropMask, bw, bh) { p ->
      onProgress(0.22f + p * 0.68f)
    }

    // Blend seam subtly using a 1-ring feathered edge over original pixels
    val feather = computeBoundaryFeather(cropMask, bw, bh, widthPx = 2)
    for (y in 0 until bh) {
      val dstRow = (by0 + y) * w + bx0
      val localRow = y * bw
      for (x in 0 until bw) {
        val idx = localRow + x
        val alpha = feather[idx]
        if (alpha > 0f) {
          val orig = pixels[dstRow + x]
          val fill = solved[idx]
          if (alpha >= 0.99f) {
            pixels[dstRow + x] = fill
          } else {
            val inv = 1f - alpha
            val r = (((orig shr 16) and 0xFF) * inv + ((fill shr 16) and 0xFF) * alpha).roundToInt()
            val g = (((orig shr 8) and 0xFF) * inv + ((fill shr 8) and 0xFF) * alpha).roundToInt()
            val b = ((orig and 0xFF) * inv + (fill and 0xFF) * alpha).roundToInt()
            pixels[dstRow + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
          }
        }
      }
    }

    val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    result.setPixels(pixels, 0, w, 0, 0, w, h)
    return result
  }

  private suspend fun solvePyramid(
    pixels: IntArray,
    mask: ByteArray,
    w: Int,
    h: Int,
    onProgress: (Float) -> Unit,
  ): IntArray {
    coroutineContext.ensureActive()

    // Base case: small enough to solve directly with onion-peel + harmonic diffusion
    if (max(w, h) <= 96) {
      return solveLevel(pixels.copyOf(), mask, w, h, initFromCoarse = false, smoothPasses = 24)
    }

    // Downsample 2x
    val nw = max(1, w / 2)
    val nh = max(1, h / 2)
    val subPixels = IntArray(nw * nh)
    val subMask = ByteArray(nw * nh)

    for (y in 0 until nh) {
      val sy = y * 2
      val sy1 = min(h - 1, sy + 1)
      for (x in 0 until nw) {
        val sx = x * 2
        val sx1 = min(w - 1, sx + 1)
        var rSum = 0
        var gSum = 0
        var bSum = 0
        var knownCount = 0
        val coords = intArrayOf(sy * w + sx, sy * w + sx1, sy1 * w + sx, sy1 * w + sx1)
        for (c in coords) {
          if (mask[c] == 0.toByte()) {
            val px = pixels[c]
            rSum += (px shr 16) and 0xFF
            gSum += (px shr 8) and 0xFF
            bSum += px and 0xFF
            knownCount++
          }
        }
        val idx = y * nw + x
        if (knownCount > 0) {
          subMask[idx] = 0
          subPixels[idx] =
            (0xFF shl 24) or ((rSum / knownCount) shl 16) or ((gSum / knownCount) shl 8) or (bSum / knownCount)
        } else {
          subMask[idx] = 1
          subPixels[idx] = pixels[sy * w + sx]
        }
      }
    }

    val coarse = solvePyramid(subPixels, subMask, nw, nh) { p -> onProgress(p * 0.65f) }

    // Upsample coarse solution to initialize masked pixels
    val work = pixels.copyOf()
    for (y in 0 until h) {
      val fy = (y.toFloat() * (nh - 1)) / max(1, h - 1)
      val y0 = floor(fy).toInt().coerceIn(0, nh - 1)
      val y1 = min(nh - 1, y0 + 1)
      val wy = fy - y0
      val row = y * w
      for (x in 0 until w) {
        val idx = row + x
        if (mask[idx] != 0.toByte()) {
          val fx = (x.toFloat() * (nw - 1)) / max(1, w - 1)
          val x0 = floor(fx).toInt().coerceIn(0, nw - 1)
          val x1 = min(nw - 1, x0 + 1)
          val wx = fx - x0

          val p00 = coarse[y0 * nw + x0]
          val p10 = coarse[y0 * nw + x1]
          val p01 = coarse[y1 * nw + x0]
          val p11 = coarse[y1 * nw + x1]

          val r = bilerp((p00 shr 16) and 0xFF, (p10 shr 16) and 0xFF, (p01 shr 16) and 0xFF, (p11 shr 16) and 0xFF, wx, wy)
          val g = bilerp((p00 shr 8) and 0xFF, (p10 shr 8) and 0xFF, (p01 shr 8) and 0xFF, (p11 shr 8) and 0xFF, wx, wy)
          val b = bilerp(p00 and 0xFF, p10 and 0xFF, p01 and 0xFF, p11 and 0xFF, wx, wy)
          work[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
      }
    }

    onProgress(0.8f)
    val smoothPasses = if (max(w, h) > 600) 8 else if (max(w, h) > 300) 12 else 18
    val refined = solveLevel(work, mask, w, h, initFromCoarse = true, smoothPasses = smoothPasses)
    onProgress(1f)
    return refined
  }

  private fun solveLevel(
    work: IntArray,
    mask: ByteArray,
    w: Int,
    h: Int,
    initFromCoarse: Boolean,
    smoothPasses: Int,
  ): IntArray {
    val total = w * h
    if (!initFromCoarse) {
      // Onion-peel inward fill from known boundary pixels
      val filled = ByteArray(total) { if (mask[it] == 0.toByte()) 1 else 0 }
      val nextFill = ArrayList<Int>(256)
      val nextColors = ArrayList<Int>(256)

      // Collect masked indices to keep passes bounded
      val remaining = ArrayList<Int>()
      for (i in 0 until total) if (mask[i] != 0.toByte()) remaining.add(i)

      var safety = max(w, h) * 2
      while (remaining.isNotEmpty() && safety-- > 0) {
        nextFill.clear()
        nextColors.clear()
        var writeIdx = 0
        for (i in 0 until remaining.size) {
          val idx = remaining[i]
          val x = idx % w
          val y = idx / w
          var rSum = 0f
          var gSum = 0f
          var bSum = 0f
          var weightSum = 0f

          for (dy in -1..1) {
            val ny = y + dy
            if (ny < 0 || ny >= h) continue
            val nrow = ny * w
            for (dx in -1..1) {
              if (dx == 0 && dy == 0) continue
              val nx = x + dx
              if (nx < 0 || nx >= w) continue
              val nIdx = nrow + nx
              if (filled[nIdx] != 0.toByte()) {
                val weight = if (dx == 0 || dy == 0) 1.0f else 0.707f
                val px = work[nIdx]
                rSum += ((px shr 16) and 0xFF) * weight
                gSum += ((px shr 8) and 0xFF) * weight
                bSum += (px and 0xFF) * weight
                weightSum += weight
              }
            }
          }

          if (weightSum > 0f) {
            nextFill.add(idx)
            val r = (rSum / weightSum).roundToInt().coerceIn(0, 255)
            val g = (gSum / weightSum).roundToInt().coerceIn(0, 255)
            val b = (bSum / weightSum).roundToInt().coerceIn(0, 255)
            nextColors.add((0xFF shl 24) or (r shl 16) or (g shl 8) or b)
          } else {
            remaining[writeIdx++] = idx
          }
        }
        while (remaining.size > writeIdx) remaining.removeAt(remaining.lastIndex)
        if (nextFill.isEmpty()) break
        for (k in nextFill.indices) {
          val idx = nextFill[k]
          work[idx] = nextColors[k]
          filled[idx] = 1
        }
      }
    }

    // Store masked pixel indices once for fast Gauss-Seidel harmonic smoothing
    val maskedIndices = IntArray(mask.count { it != 0.toByte() })
    var mCount = 0
    for (i in 0 until total) if (mask[i] != 0.toByte()) maskedIndices[mCount++] = i

    val rBuf = FloatArray(total)
    val gBuf = FloatArray(total)
    val bBuf = FloatArray(total)
    for (i in 0 until total) {
      val px = work[i]
      rBuf[i] = ((px shr 16) and 0xFF).toFloat()
      gBuf[i] = ((px shr 8) and 0xFF).toFloat()
      bBuf[i] = (px and 0xFF).toFloat()
    }

    // Successive Over-Relaxation (SOR) harmonic smoothing converges quickly
    val omega = 1.15f
    repeat(smoothPasses) {
      for (k in 0 until mCount) {
        val idx = maskedIndices[k]
        val x = idx % w
        val y = idx / w
        var rAcc = 0f
        var gAcc = 0f
        var bAcc = 0f
        var cnt = 0f

        if (x > 0) {
          val n = idx - 1
          rAcc += rBuf[n]; gAcc += gBuf[n]; bAcc += bBuf[n]; cnt += 1f
        }
        if (x + 1 < w) {
          val n = idx + 1
          rAcc += rBuf[n]; gAcc += gBuf[n]; bAcc += bBuf[n]; cnt += 1f
        }
        if (y > 0) {
          val n = idx - w
          rAcc += rBuf[n]; gAcc += gBuf[n]; bAcc += bBuf[n]; cnt += 1f
        }
        if (y + 1 < h) {
          val n = idx + w
          rAcc += rBuf[n]; gAcc += gBuf[n]; bAcc += bBuf[n]; cnt += 1f
        }
        if (cnt > 0f) {
          val inv = 1f / cnt
          rBuf[idx] = (rBuf[idx] + omega * (rAcc * inv - rBuf[idx])).coerceIn(0f, 255f)
          gBuf[idx] = (gBuf[idx] + omega * (gAcc * inv - gBuf[idx])).coerceIn(0f, 255f)
          bBuf[idx] = (bBuf[idx] + omega * (bAcc * inv - bBuf[idx])).coerceIn(0f, 255f)
        }
      }
    }

    for (k in 0 until mCount) {
      val idx = maskedIndices[k]
      val r = rBuf[idx].roundToInt().coerceIn(0, 255)
      val g = gBuf[idx].roundToInt().coerceIn(0, 255)
      val b = bBuf[idx].roundToInt().coerceIn(0, 255)
      work[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
    return work
  }

  private fun bilerp(p00: Int, p10: Int, p01: Int, p11: Int, wx: Float, wy: Float): Int {
    val top = p00 + (p10 - p00) * wx
    val bot = p01 + (p11 - p01) * wx
    return (top + (bot - top) * wy).roundToInt().coerceIn(0, 255)
  }

  private fun computeBoundaryFeather(mask: ByteArray, w: Int, h: Int, widthPx: Int): FloatArray {
    val alpha = FloatArray(w * h)
    for (i in mask.indices) {
      if (mask[i] != 0.toByte()) alpha[i] = 1f
    }
    if (widthPx <= 0) return alpha
    for (y in 0 until h) {
      val row = y * w
      for (x in 0 until w) {
        val idx = row + x
        if (mask[idx] != 0.toByte()) continue
        var minDist = widthPx + 1f
        val sy = max(0, y - widthPx)
        val ey = min(h - 1, y + widthPx)
        val sx = max(0, x - widthPx)
        val ex = min(w - 1, x + widthPx)
        for (ny in sy..ey) {
          val nrow = ny * w
          for (nx in sx..ex) {
            if (mask[nrow + nx] != 0.toByte()) {
              val dx = (x - nx).toFloat()
              val dy = (y - ny).toFloat()
              val d = sqrt(dx * dx + dy * dy)
              if (d < minDist) minDist = d
            }
          }
        }
        if (minDist <= widthPx) {
          alpha[idx] = (1f - minDist / (widthPx + 0.5f)).coerceIn(0f, 1f)
        }
      }
    }
    return alpha
  }

  private suspend fun applyFeatheredBlur(
    source: Bitmap,
    mask: ByteArray,
    onProgress: (Float) -> Unit,
  ): Bitmap {
    val w = source.width
    val h = source.height
    val pixels = IntArray(w * h)
    source.getPixels(pixels, 0, w, 0, 0, w, h)
    val blurred = pixels.copyOf()
    val radius = max(10, min(w, h) / 38)
    coroutineContext.ensureActive()
    onProgress(0.3f)
    separableBoxBlur(blurred, w, h, radius)
    onProgress(0.6f)
    separableBoxBlur(blurred, w, h, radius)
    onProgress(0.85f)

    for (i in pixels.indices) {
      if (mask[i] != 0.toByte()) {
        pixels[i] = blurred[i]
      }
    }
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    out.setPixels(pixels, 0, w, 0, 0, w, h)
    return out
  }

  private suspend fun applyMosaic(
    source: Bitmap,
    mask: ByteArray,
    onProgress: (Float) -> Unit,
  ): Bitmap {
    val w = source.width
    val h = source.height
    val pixels = IntArray(w * h)
    source.getPixels(pixels, 0, w, 0, 0, w, h)
    val block = max(10, min(w, h) / 40)
    coroutineContext.ensureActive()
    onProgress(0.4f)

    var by = 0
    while (by < h) {
      val ey = min(h, by + block)
      var bx = 0
      while (bx < w) {
        val ex = min(w, bx + block)
        var anyMasked = false
        var rSum = 0
        var gSum = 0
        var bSum = 0
        var count = 0
        for (y in by until ey) {
          val row = y * w
          for (x in bx until ex) {
            val idx = row + x
            if (mask[idx] != 0.toByte()) anyMasked = true
            val px = pixels[idx]
            rSum += (px shr 16) and 0xFF
            gSum += (px shr 8) and 0xFF
            bSum += px and 0xFF
            count++
          }
        }
        if (anyMasked && count > 0) {
          val color = (0xFF shl 24) or ((rSum / count) shl 16) or ((gSum / count) shl 8) or (bSum / count)
          for (y in by until ey) {
            val row = y * w
            for (x in bx until ex) {
              val idx = row + x
              if (mask[idx] != 0.toByte()) pixels[idx] = color
            }
          }
        }
        bx += block
      }
      by += block
    }
    onProgress(0.88f)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    out.setPixels(pixels, 0, w, 0, 0, w, h)
    return out
  }

  /** Fast Coons/bilinear boundary interpolation + subtle neighbor smoothing for video frames. */
  private fun inpaintRectFast(
    pixels: IntArray,
    w: Int,
    h: Int,
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
  ) {
    val rw = x1 - x0
    val rh = y1 - y0
    if (rw <= 0 || rh <= 0) return

    val hasLeft = x0 > 0
    val hasRight = x1 < w
    val hasTop = y0 > 0
    val hasBottom = y1 < h

    val sampleDepth = max(2, min(5, min(rw, rh) / 6))

    fun avgPixel(cx: Int, cy: Int, dx: Int, dy: Int): IntArray {
      var r = 0
      var g = 0
      var b = 0
      var c = 0
      for (k in 1..sampleDepth) {
        val sx = (cx + dx * k).coerceIn(0, w - 1)
        val sy = (cy + dy * k).coerceIn(0, h - 1)
        val px = pixels[sy * w + sx]
        r += (px shr 16) and 0xFF
        g += (px shr 8) and 0xFF
        b += px and 0xFF
        c++
      }
      return intArrayOf(r / c, g / c, b / c)
    }

    val topEdge = Array(rw) { i -> avgPixel(x0 + i, y0, 0, -1) }
    val botEdge = Array(rw) { i -> avgPixel(x0 + i, y1 - 1, 0, 1) }
    val leftEdge = Array(rh) { j -> avgPixel(x0, y0 + j, -1, 0) }
    val rightEdge = Array(rh) { j -> avgPixel(x1 - 1, y0 + j, 1, 0) }

    val c00 = topEdge.first()
    val c10 = topEdge.last()
    val c01 = botEdge.first()
    val c11 = botEdge.last()

    for (j in 0 until rh) {
      val v = if (rh == 1) 0.5f else j.toFloat() / (rh - 1)
      val yRow = (y0 + j) * w
      val wLeft = if (hasLeft) 1f / (j.coerceAtLeast(1) * 0f + (1f)) else 0f
      for (i in 0 until rw) {
        val u = if (rw == 1) 0.5f else i.toFloat() / (rw - 1)

        // Bilinear inverse-distance blend from the 4 edges (smooth & artifact-free)
        val invL = if (hasLeft) 1f / (i + 1.5f) else 0f
        val invR = if (hasRight) 1f / (rw - i + 0.5f) else 0f
        val invT = if (hasTop) 1f / (j + 1.5f) else 0f
        val invB = if (hasBottom) 1f / (rh - j + 0.5f) else 0f
        val sumW = invL + invR + invT + invB

        val r: Int
        val g: Int
        val b: Int
        if (sumW > 0f && wLeft >= 0f) {
          val wl = invL / sumW
          val wr = invR / sumW
          val wt = invT / sumW
          val wb = invB / sumW
          r =
            (leftEdge[j][0] * wl + rightEdge[j][0] * wr + topEdge[i][0] * wt + botEdge[i][0] * wb)
              .roundToInt()
              .coerceIn(0, 255)
          g =
            (leftEdge[j][1] * wl + rightEdge[j][1] * wr + topEdge[i][1] * wt + botEdge[i][1] * wb)
              .roundToInt()
              .coerceIn(0, 255)
          b =
            (leftEdge[j][2] * wl + rightEdge[j][2] * wr + topEdge[i][2] * wt + botEdge[i][2] * wb)
              .roundToInt()
              .coerceIn(0, 255)
        } else {
          r = bilerp(c00[0], c10[0], c01[0], c11[0], u, v)
          g = bilerp(c00[1], c10[1], c01[1], c11[1], u, v)
          b = bilerp(c00[2], c10[2], c01[2], c11[2], u, v)
        }

        // Feather slightly near the outer 3px of the rect for seamless integration
        val edgeDist = min(min(i, rw - 1 - i), min(j, rh - 1 - j))
        if (edgeDist < 3) {
          val alpha = (edgeDist + 1f) / 4f
          val orig = pixels[yRow + x0 + i]
          val inv = 1f - alpha
          val br = (((orig shr 16) and 0xFF) * inv + r * alpha).roundToInt()
          val bg = (((orig shr 8) and 0xFF) * inv + g * alpha).roundToInt()
          val bb = ((orig and 0xFF) * inv + b * alpha).roundToInt()
          pixels[yRow + x0 + i] = (0xFF shl 24) or (br shl 16) or (bg shl 8) or bb
        } else {
          pixels[yRow + x0 + i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
      }
    }
  }

  private fun blurRectFeathered(
    pixels: IntArray,
    w: Int,
    h: Int,
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
    radius: Int,
  ) {
    val pad = 4
    val sx0 = max(0, x0 - pad)
    val sy0 = max(0, y0 - pad)
    val sx1 = min(w, x1 + pad)
    val sy1 = min(h, y1 + pad)
    val sw = sx1 - sx0
    val sh = sy1 - sy0
    val sub = IntArray(sw * sh)
    for (y in 0 until sh) {
      System.arraycopy(pixels, (sy0 + y) * w + sx0, sub, y * sw, sw)
    }
    separableBoxBlur(sub, sw, sh, radius)
    separableBoxBlur(sub, sw, sh, radius)

    val rw = x1 - x0
    val rh = y1 - y0
    val feather = max(3, min(rw, rh) / 8)
    for (y in y0 until y1) {
      val dyEdge = min(y - y0, y1 - 1 - y)
      val dstRow = y * w
      val srcRow = (y - sy0) * sw
      for (x in x0 until x1) {
        val dxEdge = min(x - x0, x1 - 1 - x)
        val alpha = (min(dxEdge, dyEdge) / feather.toFloat()).coerceIn(0.25f, 1f)
        val orig = pixels[dstRow + x]
        val blur = sub[srcRow + (x - sx0)]
        val inv = 1f - alpha
        val r = (((orig shr 16) and 0xFF) * inv + ((blur shr 16) and 0xFF) * alpha).roundToInt()
        val g = (((orig shr 8) and 0xFF) * inv + ((blur shr 8) and 0xFF) * alpha).roundToInt()
        val b = ((orig and 0xFF) * inv + (blur and 0xFF) * alpha).roundToInt()
        pixels[dstRow + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
      }
    }
  }

  private fun mosaicRect(
    pixels: IntArray,
    w: Int,
    h: Int,
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
    blockSize: Int,
  ) {
    val bs = blockSize.coerceAtLeast(4)
    var y = y0
    while (y < y1) {
      val ey = min(y1, y + bs)
      var x = x0
      while (x < x1) {
        val ex = min(x1, x + bs)
        var rSum = 0
        var gSum = 0
        var bSum = 0
        var count = 0
        for (yy in y until ey) {
          val row = yy * w
          for (xx in x until ex) {
            val px = pixels[row + xx]
            rSum += (px shr 16) and 0xFF
            gSum += (px shr 8) and 0xFF
            bSum += px and 0xFF
            count++
          }
        }
        if (count > 0) {
          val color = (0xFF shl 24) or ((rSum / count) shl 16) or ((gSum / count) shl 8) or (bSum / count)
          for (yy in y until ey) {
            val row = yy * w
            for (xx in x until ex) {
              pixels[row + xx] = color
            }
          }
        }
        x += bs
      }
      y += bs
    }
  }

  /** Sliding-window O(w*h) separable box blur. */
  private fun separableBoxBlur(pixels: IntArray, w: Int, h: Int, radius: Int) {
    val r = radius.coerceIn(1, 32)
    val temp = IntArray(w * h)
    val window = r * 2 + 1

    // Horizontal pass
    for (y in 0 until h) {
      val row = y * w
      var rSum = 0
      var gSum = 0
      var bSum = 0
      for (dx in -r..r) {
        val px = pixels[row + dx.coerceIn(0, w - 1)]
        rSum += (px shr 16) and 0xFF
        gSum += (px shr 8) and 0xFF
        bSum += px and 0xFF
      }
      for (x in 0 until w) {
        temp[row + x] = (0xFF shl 24) or ((rSum / window) shl 16) or ((gSum / window) shl 8) or (bSum / window)
        val outPx = pixels[row + (x - r).coerceIn(0, w - 1)]
        val inPx = pixels[row + (x + r + 1).coerceIn(0, w - 1)]
        rSum += ((inPx shr 16) and 0xFF) - ((outPx shr 16) and 0xFF)
        gSum += ((inPx shr 8) and 0xFF) - ((outPx shr 8) and 0xFF)
        bSum += (inPx and 0xFF) - (outPx and 0xFF)
      }
    }

    // Vertical pass
    for (x in 0 until w) {
      var rSum = 0
      var gSum = 0
      var bSum = 0
      for (dy in -r..r) {
        val px = temp[dy.coerceIn(0, h - 1) * w + x]
        rSum += (px shr 16) and 0xFF
        gSum += (px shr 8) and 0xFF
        bSum += px and 0xFF
      }
      for (y in 0 until h) {
        pixels[y * w + x] = (0xFF shl 24) or ((rSum / window) shl 16) or ((gSum / window) shl 8) or (bSum / window)
        val outPx = temp[(y - r).coerceIn(0, h - 1) * w + x]
        val inPx = temp[(y + r + 1).coerceIn(0, h - 1) * w + x]
        rSum += ((inPx shr 16) and 0xFF) - ((outPx shr 16) and 0xFF)
        gSum += ((inPx shr 8) and 0xFF) - ((outPx shr 8) and 0xFF)
        bSum += (inPx and 0xFF) - (outPx and 0xFF)
      }
    }
  }
}
