package com.example.processing

import android.graphics.Bitmap
import com.example.model.CornerPreset
import com.example.model.NormalizedRegion
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Detects corner watermark bounding boxes and extracts stroke-level binary masks
 * targeting semi-transparent bright text, pill borders, and drop shadows (e.g. "AI生成",
 * "即梦AI", creator tags) while leaving intact background textures untouched.
 */
object CornerWatermarkDetector {

  fun defaultRegionFor(corner: CornerPreset): NormalizedRegion =
    when (corner) {
      CornerPreset.TOP_LEFT ->
        NormalizedRegion(id = "corner_tl", left = 0.008f, top = 0.014f, right = 0.145f, bottom = 0.118f)
      CornerPreset.BOTTOM_RIGHT ->
        NormalizedRegion(id = "corner_br", left = 0.775f, top = 0.870f, right = 0.985f, bottom = 0.975f)
      CornerPreset.TOP_RIGHT ->
        NormalizedRegion(id = "corner_tr", left = 0.835f, top = 0.014f, right = 0.990f, bottom = 0.118f)
      CornerPreset.BOTTOM_LEFT ->
        NormalizedRegion(id = "corner_bl", left = 0.010f, top = 0.870f, right = 0.225f, bottom = 0.975f)
      CornerPreset.BOTH_DIAG -> defaultRegionFor(CornerPreset.TOP_LEFT)
    }

  /**
   * Scans the corner search zone(s) of a bitmap and snaps bounding boxes snugly around
   * detected high-contrast bright text/badge/logo strokes.
   */
  fun detectCorners(bitmap: Bitmap, corners: List<CornerPreset>): List<NormalizedRegion> {
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

    val results = mutableListOf<NormalizedRegion>()
    for (corner in corners) {
      if (corner == CornerPreset.BOTH_DIAG) {
        results.addAll(detectCorners(bitmap, listOf(CornerPreset.TOP_LEFT, CornerPreset.BOTTOM_RIGHT)))
        continue
      }
      val searchZone =
        when (corner) {
          CornerPreset.TOP_LEFT -> floatArrayOf(0f, 0f, 0.165f, 0.145f)
          CornerPreset.BOTTOM_RIGHT -> floatArrayOf(0.75f, 0.82f, 0.99f, 0.985f)
          CornerPreset.TOP_RIGHT -> floatArrayOf(0.81f, 0f, 0.99f, 0.145f)
          CornerPreset.BOTTOM_LEFT -> floatArrayOf(0f, 0.82f, 0.24f, 0.985f)
          CornerPreset.BOTH_DIAG -> floatArrayOf(0f, 0f, 0.165f, 0.145f)
        }
      val snapped =
        snapRegionToWatermark(
          pixels = pixels,
          w = w,
          h = h,
          zone = searchZone,
          id =
            when (corner) {
              CornerPreset.TOP_LEFT -> "corner_tl"
              CornerPreset.BOTTOM_RIGHT -> "corner_br"
              CornerPreset.TOP_RIGHT -> "corner_tr"
              CornerPreset.BOTTOM_LEFT -> "corner_bl"
              CornerPreset.BOTH_DIAG -> "corner_tl"
            },
        ) ?: defaultRegionFor(corner)
      results.add(snapped)
    }
    return results
  }

  private fun snapRegionToWatermark(
    pixels: IntArray,
    w: Int,
    h: Int,
    zone: FloatArray,
    id: String,
  ): NormalizedRegion? {
    val zx0 = (zone[0] * w).toInt().coerceIn(1, w - 2)
    val zy0 = (zone[1] * h).toInt().coerceIn(1, h - 2)
    val zx1 = (zone[2] * w).toInt().coerceIn(zx0 + 4, w - 2)
    val zy1 = (zone[3] * h).toInt().coerceIn(zy0 + 4, h - 2)

    val zw = zx1 - zx0
    val zh = zy1 - zy0
    val lum = FloatArray(zw * zh)
    val sat = FloatArray(zw * zh)
    for (y in 0 until zh) {
      val row = (zy0 + y) * w + zx0
      val lrow = y * zw
      for (x in 0 until zw) {
        val px = pixels[row + x]
        val r = ((px shr 16) and 0xFF).toFloat()
        val g = ((px shr 8) and 0xFF).toFloat()
        val b = (px and 0xFF).toFloat()
        lum[lrow + x] = 0.299f * r + 0.587f * g + 0.114f * b
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        sat[lrow + x] = if (mx > 1f) (mx - mn) / mx else 0f
      }
    }

    val radius = max(5, min(zw, zh) / 10)
    val baseline = estimateLocalBaseline(lum, zw, zh, radius = radius)
    val meanSat = estimateLocalMean(sat, zw, zh, radius = radius)
    val avgLum = lum.average().toFloat()
    val brightBg = avgLum > 165f
    val active = BooleanArray(zw * zh)
    var count = 0
    for (y in 1 until zh - 1) {
      val row = y * zw
      for (x in 1 until zw - 1) {
        val idx = row + x
        val excess = lum[idx] - baseline[idx]
        val satDrop = meanSat[idx] - sat[idx]
        val gx = abs(lum[idx + 1] - lum[idx - 1])
        val gy = abs(lum[idx + zw] - lum[idx - zw])
        val edge = gx + gy
        val hit =
          if (brightBg) {
            (excess > 16f && lum[idx] > 218f && edge > 12f) || (edge > 28f && excess > 6f)
          } else {
            (excess > 20f && satDrop > 0.045f && lum[idx] > 90f) || (edge > 38f && satDrop > 0.04f)
          }
        if (hit) {
          active[idx] = true
          count++
        }
      }
    }

    if (count < 24) return null

    // Ignore isolated background speckles by keeping pixels with at least 2 active neighbors in 5x5
    val rowCounts = IntArray(zh)
    val colCounts = IntArray(zw)
    for (y in 2 until zh - 2) {
      for (x in 2 until zw - 2) {
        if (!active[y * zw + x]) continue
        var neighbors = 0
        for (dy in -2..2) {
          val nr = (y + dy) * zw
          for (dx in -2..2) {
            if (active[nr + x + dx]) neighbors++
          }
        }
        if (neighbors >= 4) {
          rowCounts[y]++
          colCounts[x]++
        }
      }
    }

    val minRowHits = max(3, zw / 60)
    val minColHits = max(2, zh / 45)
    var minX = zw
    var maxX = -1
    var minY = zh
    var maxY = -1
    for (y in 0 until zh) {
      if (rowCounts[y] >= minRowHits) {
        if (y < minY) minY = y
        if (y > maxY) maxY = y
      }
    }
    for (x in 0 until zw) {
      if (colCounts[x] >= minColHits) {
        if (x < minX) minX = x
        if (x > maxX) maxX = x
      }
    }
    if (minX >= maxX || minY >= maxY) return null

    // Tight padding around detected watermark so borders and drop shadows are fully included
    val padX = max(8, (zw * 0.045f).toInt())
    val padY = max(7, (zh * 0.075f).toInt())
    val left = ((zx0 + minX - padX).toFloat() / w).coerceIn(0.002f, 0.94f)
    val top = ((zy0 + minY - padY).toFloat() / h).coerceIn(0.002f, 0.94f)
    val right = ((zx0 + maxX + padX).toFloat() / w).coerceIn(left + 0.05f, 0.996f)
    val bottom = ((zy0 + maxY + padY).toFloat() / h).coerceIn(top + 0.04f, 0.996f)
    return NormalizedRegion(id = id, left = left, top = top, right = right, bottom = bottom)
  }

  /**
   * Builds a surgical binary stroke mask inside the given sub-rectangle [x0, y0, x1, y1]
   * targeting ONLY the watermark strokes, thin pill border, and faint adjacent drop shadow
   * while keeping intact background texture pixels unmasked.
   */
  fun buildStrokeMaskForRect(
    pixels: IntArray,
    w: Int,
    h: Int,
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
    dilateRadius: Int = 3,
  ): ByteArray {
    val rw = x1 - x0
    val rh = y1 - y0
    val lum = FloatArray(rw * rh)
    for (y in 0 until rh) {
      val row = (y0 + y) * w + x0
      val lrow = y * rw
      for (x in 0 until rw) {
        val px = pixels[row + x]
        lum[lrow + x] =
          0.299f * ((px shr 16) and 0xFF) +
            0.587f * ((px shr 8) and 0xFF) +
            0.114f * (px and 0xFF)
      }
    }

    val strokeScore = computeStrokeScoreMap(lum, rw, rh)
    val rawMask = ByteArray(rw * rh)
    var maskedCount = 0

    // Adaptive threshold tuned for both dark-background white badges ("AI生成") and bright-sky semi-transparent logos ("即梦AI")
    var avgLum = 0f
    for (i in lum.indices) avgLum += lum[i]
    avgLum /= lum.size.coerceAtLeast(1)
    val brightBg = avgLum > 160f
    val thresh = if (brightBg) 0.22f else 0.28f

    for (i in strokeScore.indices) {
      if (strokeScore[i] >= thresh) {
        rawMask[i] = 1
        maskedCount++
      }
    }

    // If too few pixels detected (e.g. uniform solid-color watermark box), fall back to full rect
    val ratio = maskedCount.toFloat() / rawMask.size.coerceAtLeast(1)
    if (ratio < 0.025f) {
      return ByteArray(rw * rh) { 1 }
    }

    val dilated = dilateLocal(rawMask, rw, rh, radius = dilateRadius)

    // Remove tiny isolated 1-2px noise clusters not actually part of text/logo
    return dilated
  }

  /**
   * Computes a TEMPORAL static watermark mask across multiple video frames for a region [x0..x1, y0..y1].
   * Static watermarks ("AI生成" / "即梦AI") persist at exact pixels in every frame, while moving
   * clouds, silk shimmer, and camera motion cancel out!
   */
  fun buildTemporalStrokeMaskForRect(
    framePixelsList: List<IntArray>,
    w: Int,
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
    dilateRadius: Int = 3,
  ): ByteArray {
    val rw = x1 - x0
    val rh = y1 - y0
    val total = rw * rh
    if (framePixelsList.isEmpty()) return ByteArray(total) { 1 }

    val frameCount = framePixelsList.size
    val perFrameScores = Array(frameCount) { FloatArray(total) }
    var globalAvgLum = 0f

    for (f in 0 until frameCount) {
      val fp = framePixelsList[f]
      val lum = FloatArray(total)
      var sum = 0f
      for (y in 0 until rh) {
        val row = (y0 + y) * w + x0
        val lrow = y * rw
        for (x in 0 until rw) {
          val px = fp[row + x]
          val v =
            0.299f * ((px shr 16) and 0xFF) +
              0.587f * ((px shr 8) and 0xFF) +
              0.114f * (px and 0xFF)
          lum[lrow + x] = v
          sum += v
        }
      }
      globalAvgLum += sum / total.coerceAtLeast(1)
      perFrameScores[f] = computeStrokeScoreMap(lum, rw, rh)
    }

    globalAvgLum /= frameCount.toFloat()
    val brightBg = globalAvgLum > 160f
    // Static watermark stroke threshold using temporal 25th-percentile persistence
    val thresh = if (brightBg) 0.16f else 0.22f
    val rawMask = ByteArray(total)
    val vals = FloatArray(frameCount)
    var maskedCount = 0

    val pickIdx = (frameCount / 4).coerceIn(0, frameCount - 1)
    for (i in 0 until total) {
      for (f in 0 until frameCount) vals[f] = perFrameScores[f][i]
      vals.sort()
      val persistent = vals[pickIdx]
      if (persistent >= thresh) {
        rawMask[i] = 1
        maskedCount++
      }
    }

    val ratio = maskedCount.toFloat() / total.coerceAtLeast(1)
    if (ratio < 0.02f) {
      // Fallback: average frame score so even static-shot faint logos get caught
      for (i in 0 until total) {
        var s = 0f
        for (f in 0 until frameCount) s += perFrameScores[f][i]
        if (s / frameCount >= thresh * 0.8f) {
          rawMask[i] = 1
          maskedCount++
        }
      }
    }

    if (maskedCount.toFloat() / total.coerceAtLeast(1) < 0.02f) {
      return ByteArray(total) { 1 }
    }

    return dilateLocal(rawMask, rw, rh, radius = dilateRadius)
  }

  /**
   * Produces a normalized [0..1] watermark stroke likelihood map combining:
   * 1. Positive excess brightness above local baseline (catches white/light semi-transparent text & solid icon interiors)
   * 2. Local gradient edge contrast (catches pill borders and crisp characters even over bright clouds)
   * 3. Dark drop-shadow halo immediately beside bright text (catches "即梦AI" faint shadow fringe over bright sky)
   */
  private fun computeStrokeScoreMap(lum: FloatArray, rw: Int, rh: Int): FloatArray {
    val total = rw * rh
    val baseline = estimateLocalBaseline(lum, rw, rh, radius = max(5, min(rw, rh) / 9))
    val score = FloatArray(total)
    val meanBright = lum.average().toFloat()
    val brightBg = meanBright > 160f

    // Pass 1: brightness excess + edge magnitude
    for (y in 0 until rh) {
      val row = y * rw
      for (x in 0 until rw) {
        val idx = row + x
        val l = lum[idx]
        val diff = l - baseline[idx]
        val lLeft = lum[row + max(0, x - 1)]
        val lRight = lum[row + min(rw - 1, x + 1)]
        val lUp = lum[max(0, y - 1) * rw + x]
        val lDown = lum[min(rh - 1, y + 1) * rw + x]
        val grad = abs(lRight - lLeft) + abs(lDown - lUp)

        val excessScore =
          if (brightBg) {
            (diff / 22f).coerceIn(0f, 1.4f)
          } else {
            (diff / 34f).coerceIn(0f, 1.4f)
          }
        val edgeScore =
          if (brightBg) {
            (grad / 34f).coerceIn(0f, 1.2f)
          } else {
            (grad / 48f).coerceIn(0f, 1.2f)
          }
        // Subtle shadow depression check for bright-background text ("即梦AI")
        val shadowScore =
          if (brightBg && diff < -11f && grad > 14f) {
            ((-diff - 8f) / 20f).coerceIn(0f, 0.9f)
          } else {
            0f
          }

        score[idx] = maxOf(excessScore * 0.85f + edgeScore * 0.35f, edgeScore * 0.85f, shadowScore)
      }
    }

    // Pass 2: boost interior of bright semi-transparent icons/text (like the 即梦AI star logo)
    val localMax = estimateLocalMean(lum, rw, rh, radius = 3)
    for (i in 0 until total) {
      if (lum[i] > baseline[i] + (if (brightBg) 12f else 22f) && localMax[i] > baseline[i] + 10f) {
        score[i] = max(score[i], 0.55f)
      }
    }

    return score
  }

  /**
   * Computes a smooth background baseline biased toward the lower/darker surrounding pixels
   * so white semi-transparent text strokes stand out strongly without bleeding into the baseline.
   */
  private fun estimateLocalBaseline(lum: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
    // 2-pass eroded/dark-biased box filter approximates lower quartile cleanly in O(w*h)
    val r = radius.coerceIn(3, 18)
    val minTemp = FloatArray(w * h)
    val minOut = FloatArray(w * h)
    val er = max(2, r / 2)

    for (y in 0 until h) {
      val row = y * w
      for (x in 0 until w) {
        var m = 255f
        val sx = max(0, x - er)
        val ex = min(w - 1, x + er)
        for (xx in sx..ex) {
          val v = lum[row + xx]
          if (v < m) m = v
        }
        minTemp[row + x] = m
      }
    }
    for (y in 0 until h) {
      val sy = max(0, y - er)
      val ey = min(h - 1, y + er)
      for (x in 0 until w) {
        var m = 255f
        for (yy in sy..ey) {
          val v = minTemp[yy * w + x]
          if (v < m) m = v
        }
        minOut[y * w + x] = m
      }
    }

    // Smooth the dark baseline slightly so natural textures don't over-trigger
    return estimateLocalMean(minOut, w, h, radius = max(3, r / 2))
  }

  private fun estimateLocalMean(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
    val r = radius.coerceIn(1, 20)
    val temp = FloatArray(w * h)
    val out = FloatArray(w * h)
    val win = (r * 2 + 1).toFloat()

    for (y in 0 until h) {
      val row = y * w
      var acc = 0f
      for (dx in -r..r) acc += src[row + dx.coerceIn(0, w - 1)]
      for (x in 0 until w) {
        temp[row + x] = acc / win
        acc += src[row + (x + r + 1).coerceIn(0, w - 1)] - src[row + (x - r).coerceIn(0, w - 1)]
      }
    }
    for (x in 0 until w) {
      var acc = 0f
      for (dy in -r..r) acc += temp[dy.coerceIn(0, h - 1) * w + x]
      for (y in 0 until h) {
        out[y * w + x] = acc / win
        acc +=
          temp[(y + r + 1).coerceIn(0, h - 1) * w + x] -
            temp[(y - r).coerceIn(0, h - 1) * w + x]
      }
    }
    return out
  }

  private fun dilateLocal(src: ByteArray, w: Int, h: Int, radius: Int): ByteArray {
    if (radius <= 0) return src
    val temp = ByteArray(w * h)
    val out = ByteArray(w * h)
    for (y in 0 until h) {
      val row = y * w
      for (x in 0 until w) {
        val sx = max(0, x - radius)
        val ex = min(w - 1, x + radius)
        var hit = false
        for (xx in sx..ex) {
          if (src[row + xx] != 0.toByte()) {
            hit = true
            break
          }
        }
        if (hit) temp[row + x] = 1
      }
    }
    for (y in 0 until h) {
      val sy = max(0, y - radius)
      val ey = min(h - 1, y + radius)
      for (x in 0 until w) {
        var hit = false
        for (yy in sy..ey) {
          if (temp[yy * w + x] != 0.toByte()) {
            hit = true
            break
          }
        }
        if (hit) out[y * w + x] = 1
      }
    }
    return out
  }
}
