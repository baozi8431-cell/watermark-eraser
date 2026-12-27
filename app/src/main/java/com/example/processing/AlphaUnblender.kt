package com.example.processing

import android.graphics.Bitmap
import com.example.model.NormalizedRegion
import com.example.model.WatermarkTone
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * True Inverse Alpha Unblending engine for semi-transparent watermarks (e.g. "AI生成",
 * "即梦AI", creator tags, platform corner marks).
 *
 * Instead of covering, blurring, or throwing away pixels under the watermark, solves the
 * physical alpha-compositing equation:
 *
 *   I(x,y) = (1 - α(x,y)) * B(x,y) + α(x,y) * C_wm
 *   => B(x,y) = (I(x,y) - α(x,y) * C_wm) / (1 - α(x,y))
 *
 * Because α is solved as a single scalar matte (and validated across frames for video),
 * underlying textures, brocade folds, shadows, and cloud grain are genuinely restored.
 */
object AlphaUnblender {

  data class UnblendParams(
    val strength: Float = 1.0f, // 0.4 .. 1.5 multiplier on estimated alpha
    val tone: WatermarkTone = WatermarkTone.AUTO,
  )

  /**
   * Computes a pixel-accurate matte for a single watermark region [x0..x1, y0..y1]:
   * - sign = +1: standard RGB alpha-blended light/white watermark (I = (1 - α)B + α·255)
   * - sign = +2: neutral luminance/additive light watermark (I = B + ΔL, common in "AI生成" pills)
   * - sign = -1: dark drop-shadow / dark watermark (I = (1 - α)B)
   * - sign =  0: untouched background pixel
   */
  data class RegionAlphaMatte(
    val width: Int,
    val height: Int,
    val alpha: FloatArray,
    val sign: ByteArray,
    val deltaLuma: FloatArray = FloatArray(alpha.size),
  )

  fun unblendRegionInPlace(
    pixels: IntArray,
    w: Int,
    h: Int,
    region: NormalizedRegion,
    params: UnblendParams = UnblendParams(),
    precomputedMatte: RegionAlphaMatte? = null,
  ) {
    val r = region.normalized()
    if (!r.isValid()) return
    val x0 = (r.left * w).toInt().coerceIn(0, w - 2)
    val y0 = (r.top * h).toInt().coerceIn(0, h - 2)
    val x1 = (r.right * w).toInt().coerceIn(x0 + 2, w)
    val y1 = (r.bottom * h).toInt().coerceIn(y0 + 2, h)
    val rw = x1 - x0
    val rh = y1 - y0

    val matte =
      precomputedMatte?.takeIf { it.width == rw && it.height == rh }
        ?: estimateSingleFrameMatte(pixels, w, h, x0, y0, x1, y1, params.tone)

    applyInverseAlpha(pixels, w, h, x0, y0, x1, y1, matte, params.strength)
  }

  /**
   * Estimates a rock-solid static watermark matte from a single image region using
   * white-shift / saturation-drop analysis + local background interpolation strictly from
   * unmasked surrounding pixels, then automatically selects whether the watermark follows
   * neutral additive/luma compositing or standard RGB alpha compositing.
   */
  fun estimateSingleFrameMatte(
    pixels: IntArray,
    w: Int,
    h: Int,
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
    tone: WatermarkTone = WatermarkTone.AUTO,
  ): RegionAlphaMatte {
    val rw = x1 - x0
    val rh = y1 - y0
    val total = rw * rh

    val rArr = FloatArray(total)
    val gArr = FloatArray(total)
    val bArr = FloatArray(total)
    val lum = FloatArray(total)
    val sat = FloatArray(total)

    var sumLum = 0f
    for (y in 0 until rh) {
      val srcRow = (y0 + y) * w + x0
      val dstRow = y * rw
      for (x in 0 until rw) {
        val px = pixels[srcRow + x]
        val cr = ((px shr 16) and 0xFF).toFloat()
        val cg = ((px shr 8) and 0xFF).toFloat()
        val cb = (px and 0xFF).toFloat()
        val idx = dstRow + x
        rArr[idx] = cr
        gArr[idx] = cg
        bArr[idx] = cb
        val l = 0.299f * cr + 0.587f * cg + 0.114f * cb
        lum[idx] = l
        sumLum += l
        val mx = max(cr, max(cg, cb))
        val mn = min(cr, min(cg, cb))
        sat[idx] = if (mx > 1f) (mx - mn) / mx else 0f
      }
    }
    val avgLum = sumLum / total.coerceAtLeast(1)
    val isBrightBg = avgLum > 165f

    // Step 1: Identify candidate watermark pixels using white-shift / saturation-drop / dark-shadow analysis
    val bgLum = estimateLowerPercentileBaseline(lum, rw, rh, radius = max(5, min(rw, rh) / 9))
    val highLum = estimateUpperPercentileBaseline(lum, rw, rh, radius = max(5, min(rw, rh) / 9))
    val bgSat = estimateLocalMean(sat, rw, rh, radius = max(5, min(rw, rh) / 8))

    val isCandidate = BooleanArray(total)
    for (y in 0 until rh) {
      val row = y * rw
      for (x in 0 until rw) {
        val idx = row + x
        val l = lum[idx]
        val lDiffUp = l - bgLum[idx]
        val lDiffDown = highLum[idx] - l
        val satDrop = bgSat[idx] - sat[idx]

        val gL = abs(lum[row + min(rw - 1, x + 1)] - lum[row + max(0, x - 1)])
        val gV = abs(lum[min(rh - 1, y + 1) * rw + x] - lum[max(0, y - 1) * rw + x])
        val edge = gL + gV

        val lightHit =
          if (isBrightBg) {
            (lDiffUp > 10f && l > 224f && edge > 8f) || (edge > 20f && lDiffUp > 5f)
          } else {
            (lDiffUp > 16f && satDrop > 0.04f) || (lDiffUp > 24f) || (edge > 28f && lDiffUp > 9f)
          }
        val darkHit =
          if (isBrightBg) {
            (lDiffDown > 14f && l < highLum[idx] - 10f && edge > 12f) || (lDiffDown > 22f && l < avgLum - 16f)
          } else {
            false
          }

        isCandidate[idx] =
          when (tone) {
            WatermarkTone.LIGHT -> lightHit
            WatermarkTone.DARK -> darkHit
            WatermarkTone.AUTO -> lightHit || darkHit
          }
      }
    }

    // Dilate candidate mask by 1px for anti-aliased fringe recovery (NOT for blurring/covering!)
    val dilatedMask = ByteArray(total)
    for (y in 0 until rh) {
      val row = y * rw
      for (x in 0 until rw) {
        var hit = false
        for (dy in -1..1) {
          val ny = y + dy
          if (ny < 0 || ny >= rh) continue
          val nr = ny * rw
          for (dx in -1..1) {
            val nx = x + dx
            if (nx in 0 until rw && isCandidate[nr + nx]) {
              hit = true
              break
            }
          }
          if (hit) break
        }
        if (hit) dilatedMask[row + x] = 1
      }
    }

    // Step 2: Reconstruct clean RGB background baseline strictly from unmasked pixels around each stroke
    val bgR = rArr.copyOf()
    val bgG = gArr.copyOf()
    val bgB = bArr.copyOf()
    inpaintFloatChannels(bgR, bgG, bgB, dilatedMask, rw, rh, passes = 14)

    // Step 3: Auto-detect whether this region's light watermark uses neutral additive/luma shift
    // (ΔR ≈ ΔG ≈ ΔB, common in YCbCr/luma-offset badges like "AI生成") or standard RGB alpha blending.
    var addErrSum = 0f
    var alphaErrSum = 0f
    var modelSamples = 0
    for (i in 0 until total) {
      if (dilatedMask[i] == 0.toByte()) continue
      val dR = rArr[i] - bgR[i]
      val dG = gArr[i] - bgG[i]
      val dB = bArr[i] - bgB[i]
      val bgSpread = max(bgR[i], max(bgG[i], bgB[i])) - min(bgR[i], min(bgG[i], bgB[i]))
      if (bgSpread < 24f || dR < 10f || dG < 10f || dB < 10f) continue
      val dL = 0.299f * dR + 0.587f * dG + 0.114f * dB
      if (dL < 14f) continue

      val errAdd = abs(dR - dL) + abs(dG - dL) + abs(dB - dL)

      val dwR = (255f - bgR[i]).coerceAtLeast(16f)
      val dwG = (255f - bgG[i]).coerceAtLeast(16f)
      val dwB = (255f - bgB[i]).coerceAtLeast(16f)
      val aEst =
        ((dR / dwR) * dwR + (dG / dwG) * dwG + (dB / dwB) * dwB) / (dwR + dwG + dwB)
      val aClamped = aEst.coerceIn(0f, 0.94f)
      val errAlpha =
        abs(dR - aClamped * (255f - bgR[i])) +
          abs(dG - aClamped * (255f - bgG[i])) +
          abs(dB - aClamped * (255f - bgB[i]))

      addErrSum += errAdd
      alphaErrSum += errAlpha
      modelSamples++
    }
    val preferAdditiveLuma = !isBrightBg && modelSamples >= 12 && addErrSum < alphaErrSum * 0.85f

    // Step 4: Solve per-pixel alpha / deltaLuma matte
    val alpha = FloatArray(total)
    val deltaLuma = FloatArray(total)
    val sign = ByteArray(total)

    for (i in 0 until total) {
      if (dilatedMask[i] == 0.toByte()) continue

      val dR = rArr[i] - bgR[i]
      val dG = gArr[i] - bgG[i]
      val dB = bArr[i] - bgB[i]
      val dL = 0.299f * dR + 0.587f * dG + 0.114f * dB

      val denomWR = 255f - bgR[i]
      val denomWG = 255f - bgG[i]
      val denomWB = 255f - bgB[i]

      var wSum = 0f
      var aSum = 0f
      if (denomWR > 16f && dR > 2f) {
        aSum += (dR / denomWR).coerceIn(0f, 0.94f) * denomWR
        wSum += denomWR
      }
      if (denomWG > 16f && dG > 2f) {
        aSum += (dG / denomWG).coerceIn(0f, 0.94f) * denomWG
        wSum += denomWG
      }
      if (denomWB > 16f && dB > 2f) {
        aSum += (dB / denomWB).coerceIn(0f, 0.94f) * denomWB
        wSum += denomWB
      }
      val alphaLight = if (wSum > 0f) aSum / wSum else 0f

      val isConsistentWhite =
        if (isBrightBg) {
          (dR > 2f || dG > 2f || dB > 2f) && alphaLight >= 0.08f
        } else {
          val minBoost = min(dG, dB)
          alphaLight >= 0.04f && (minBoost > 3f || (dR > 12f && (dG + dB) > 10f))
        }

      // Compute clean additive neutral delta only when all 3 channels shifted up consistently
      val minD = min(dR, min(dG, dB))
      val maxD = max(dR, max(dG, dB))
      val isNeutralAdd = minD > 3f && dL > 5f && (maxD - minD) <= max(18f, dL * 0.65f)

      // Dark drop-shadow alpha estimate: I = (1 - α) * B  =>  α = (B - I) / B
      var dwSum = 0f
      var daSum = 0f
      if (bgR[i] > 28f && dR < -3f) {
        daSum += (-dR / bgR[i]).coerceIn(0f, 0.72f) * bgR[i]
        dwSum += bgR[i]
      }
      if (bgG[i] > 28f && dG < -3f) {
        daSum += (-dG / bgG[i]).coerceIn(0f, 0.72f) * bgG[i]
        dwSum += bgG[i]
      }
      if (bgB[i] > 28f && dB < -3f) {
        daSum += (-dB / bgB[i]).coerceIn(0f, 0.72f) * bgB[i]
        dwSum += bgB[i]
      }
      val alphaDark = if (dwSum > 0f) daSum / dwSum else 0f
      val isConsistentDark = dR < -3f && dG < -3f && dB < -3f && alphaDark >= 0.05f

      fun storeLight() {
        if (preferAdditiveLuma && isNeutralAdd) {
          val safeDelta = min(dL, min(rArr[i], min(gArr[i], bArr[i])) + 4f).coerceIn(0f, 180f)
          deltaLuma[i] = safeDelta
          alpha[i] = (safeDelta / 220f).coerceIn(0f, 0.88f)
          sign[i] = 2
        } else {
          alpha[i] = alphaLight.coerceIn(0f, 0.90f)
          deltaLuma[i] = dL.coerceIn(0f, 180f)
          sign[i] = 1
        }
      }

      when (tone) {
        WatermarkTone.LIGHT -> {
          if (isConsistentWhite) storeLight()
        }
        WatermarkTone.DARK -> {
          if (isConsistentDark) {
            alpha[i] = alphaDark.coerceIn(0f, 0.68f)
            sign[i] = -1
          }
        }
        WatermarkTone.AUTO -> {
          if (isConsistentWhite && alphaLight >= alphaDark * 0.75f) {
            storeLight()
          } else if (isConsistentDark && isBrightBg) {
            alpha[i] = alphaDark.coerceIn(0f, 0.68f)
            sign[i] = -1
          }
        }
      }
    }

    return RegionAlphaMatte(
      width = rw,
      height = rh,
      alpha = suppressSinglePixelNoise(alpha, rw, rh),
      sign = sign,
      deltaLuma = suppressSinglePixelNoise(deltaLuma, rw, rh),
    )
  }

  /**
   * Computes a TEMPORAL static watermark matte across multiple video frames so moving
   * background features (clouds, shimmering silk, camera pan) cancel out, while the
   * static corner badge ("AI生成" / "即梦AI") converges to its exact true shift/opacity.
   */
  fun estimateTemporalVideoMatte(
    framePixelsList: List<IntArray>,
    w: Int,
    h: Int,
    region: NormalizedRegion,
    tone: WatermarkTone = WatermarkTone.AUTO,
  ): RegionAlphaMatte {
    val r = region.normalized()
    val x0 = (r.left * w).toInt().coerceIn(0, w - 2)
    val y0 = (r.top * h).toInt().coerceIn(0, h - 2)
    val x1 = (r.right * w).toInt().coerceIn(x0 + 2, w)
    val y1 = (r.bottom * h).toInt().coerceIn(y0 + 2, h)
    val rw = x1 - x0
    val rh = y1 - y0
    val total = rw * rh
    if (framePixelsList.isEmpty()) {
      return RegionAlphaMatte(rw, rh, FloatArray(total), ByteArray(total), FloatArray(total))
    }

    val perFrame =
      framePixelsList.map { fp ->
        estimateSingleFrameMatte(fp, w, h, x0, y0, x1, y1, tone)
      }
    val n = perFrame.size
    val outAlpha = FloatArray(total)
    val outDelta = FloatArray(total)
    val outSign = ByteArray(total)
    val scratch = FloatArray(n)
    val dScratch = FloatArray(n)
    val thresholdVotes = (n + 1) / 2

    for (i in 0 until total) {
      var lightVotes = 0
      var addVotes = 0
      var darkVotes = 0
      for (f in 0 until n) {
        val s = perFrame[f].sign[i]
        if (s > 0) {
          lightVotes++
          if (s == 2.toByte()) addVotes++
        } else if (s < 0) {
          darkVotes++
        }
      }
      if (lightVotes >= thresholdVotes) {
        var c = 0
        for (f in 0 until n) {
          if (perFrame[f].sign[i] > 0) {
            scratch[c] = perFrame[f].alpha[i]
            dScratch[c] = perFrame[f].deltaLuma[i]
            c++
          }
        }
        scratch.sort(0, c)
        dScratch.sort(0, c)
        val pick = (c * 0.42f).toInt().coerceIn(0, c - 1)
        outAlpha[i] = scratch[pick]
        outDelta[i] = dScratch[pick]
        outSign[i] = if (addVotes >= (lightVotes + 1) / 2) 2 else 1
      } else if (darkVotes >= thresholdVotes) {
        var c = 0
        for (f in 0 until n) if (perFrame[f].sign[i] < 0) scratch[c++] = perFrame[f].alpha[i]
        scratch.sort(0, c)
        val pick = (c * 0.42f).toInt().coerceIn(0, c - 1)
        outAlpha[i] = scratch[pick]
        outSign[i] = -1
      }
    }

    return RegionAlphaMatte(
      width = rw,
      height = rh,
      alpha = suppressSinglePixelNoise(outAlpha, rw, rh),
      sign = outSign,
      deltaLuma = suppressSinglePixelNoise(outDelta, rw, rh),
    )
  }

  /**
   * Applies exact physical watermark inversion directly to each watermark pixel inside
   * [x0..x1, y0..y1]. Leaves untouched background pixels bit-for-bit identical.
   */
  private fun applyInverseAlpha(
    pixels: IntArray,
    w: Int,
    h: Int,
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
    matte: RegionAlphaMatte,
    strength: Float,
  ) {
    val rw = x1 - x0
    val rh = y1 - y0
    val total = rw * rh
    val mult = strength.coerceIn(0.35f, 1.55f)

    // Fallback background interpolation ONLY for near-opaque RGB alpha pixels (α > 0.72)
    var needFallback = false
    val opaqueMask = ByteArray(total)
    for (i in 0 until total) {
      if (matte.sign[i] == 1.toByte()) {
        val aEff = (matte.alpha[i] * mult).coerceIn(0f, 0.94f)
        if (aEff > 0.72f) {
          opaqueMask[i] = 1
          needFallback = true
        }
      }
    }

    val fbR: FloatArray?
    val fbG: FloatArray?
    val fbB: FloatArray?
    if (needFallback) {
      fbR = FloatArray(total)
      fbG = FloatArray(total)
      fbB = FloatArray(total)
      for (y in 0 until rh) {
        val sr = (y0 + y) * w + x0
        val dr = y * rw
        for (x in 0 until rw) {
          val px = pixels[sr + x]
          fbR[dr + x] = ((px shr 16) and 0xFF).toFloat()
          fbG[dr + x] = ((px shr 8) and 0xFF).toFloat()
          fbB[dr + x] = (px and 0xFF).toFloat()
        }
      }
      inpaintFloatChannels(fbR, fbG, fbB, opaqueMask, rw, rh, passes = 12)
    } else {
      fbR = null
      fbG = null
      fbB = null
    }

    for (y in 0 until rh) {
      val row = (y0 + y) * w + x0
      val mRow = y * rw
      for (x in 0 until rw) {
        val idx = mRow + x
        val s = matte.sign[idx]
        if (s == 0.toByte()) continue
        val px = pixels[row + x]
        val cr = ((px shr 16) and 0xFF).toFloat()
        val cg = ((px shr 8) and 0xFF).toFloat()
        val cb = (px and 0xFF).toFloat()

        var recR: Float
        var recG: Float
        var recB: Float
        if (s == 2.toByte()) {
          // Neutral luminance/additive subtraction: B = I - ΔL (zero color shift on red/colored silk!)
          val d = matte.deltaLuma[idx] * mult
          if (d < 2f) continue
          recR = (cr - d).coerceIn(0f, 255f)
          recG = (cg - d).coerceIn(0f, 255f)
          recB = (cb - d).coerceIn(0f, 255f)
        } else {
          val rawA = matte.alpha[idx]
          if (rawA < 0.025f) continue
          val a = (rawA * mult).coerceIn(0f, 0.90f)
          val inv = (1f - a).coerceAtLeast(0.10f)
          if (s > 0) {
            // Standard light/white RGB inverse alpha: B = (I - α * 255) / (1 - α)
            recR = ((cr - a * 255f) / inv).coerceIn(0f, 255f)
            recG = ((cg - a * 255f) / inv).coerceIn(0f, 255f)
            recB = ((cb - a * 255f) / inv).coerceIn(0f, 255f)
          } else {
            // Dark drop-shadow inverse alpha: B = I / (1 - α)
            recR = (cr / inv).coerceIn(0f, 255f)
            recG = (cg / inv).coerceIn(0f, 255f)
            recB = (cb / inv).coerceIn(0f, 255f)
          }
          if (s == 1.toByte() && a > 0.72f && fbR != null && fbG != null && fbB != null) {
            val blend = ((a - 0.72f) / 0.18f).coerceIn(0f, 1f)
            val keep = 1f - blend
            recR = recR * keep + fbR[idx] * blend
            recG = recG * keep + fbG[idx] * blend
            recB = recB * keep + fbB[idx] * blend
          }
        }

        pixels[row + x] =
          (0xFF shl 24) or
            (recR.roundToInt().coerceIn(0, 255) shl 16) or
            (recG.roundToInt().coerceIn(0, 255) shl 8) or
            recB.roundToInt().coerceIn(0, 255)
      }
    }
  }

  /** Fast onion-peel + SOR harmonic solver restricted strictly to floating RGB channels. */
  private fun inpaintFloatChannels(
    r: FloatArray,
    g: FloatArray,
    b: FloatArray,
    mask: ByteArray,
    w: Int,
    h: Int,
    passes: Int,
  ) {
    val total = w * h
    val filled = ByteArray(total) { if (mask[it] == 0.toByte()) 1 else 0 }
    val remaining = ArrayList<Int>()
    for (i in 0 until total) if (mask[i] != 0.toByte()) remaining.add(i)
    val nextIdx = ArrayList<Int>(remaining.size)
    val nextR = ArrayList<Float>(remaining.size)
    val nextG = ArrayList<Float>(remaining.size)
    val nextB = ArrayList<Float>(remaining.size)

    var guard = max(w, h) * 2
    while (remaining.isNotEmpty() && guard-- > 0) {
      nextIdx.clear(); nextR.clear(); nextG.clear(); nextB.clear()
      var keep = 0
      for (k in 0 until remaining.size) {
        val idx = remaining[k]
        val x = idx % w
        val y = idx / w
        var rs = 0f; var gs = 0f; var bs = 0f; var ws = 0f
        for (dy in -1..1) {
          val ny = y + dy
          if (ny < 0 || ny >= h) continue
          val nr = ny * w
          for (dx in -1..1) {
            if (dx == 0 && dy == 0) continue
            val nx = x + dx
            if (nx < 0 || nx >= w) continue
            val ni = nr + nx
            if (filled[ni] != 0.toByte()) {
              val wt = if (dx == 0 || dy == 0) 1f else 0.707f
              rs += r[ni] * wt; gs += g[ni] * wt; bs += b[ni] * wt; ws += wt
            }
          }
        }
        if (ws > 0f) {
          nextIdx.add(idx)
          nextR.add(rs / ws); nextG.add(gs / ws); nextB.add(bs / ws)
        } else {
          remaining[keep++] = idx
        }
      }
      while (remaining.size > keep) remaining.removeAt(remaining.lastIndex)
      if (nextIdx.isEmpty()) break
      for (k in nextIdx.indices) {
        val idx = nextIdx[k]
        r[idx] = nextR[k]; g[idx] = nextG[k]; b[idx] = nextB[k]
        filled[idx] = 1
      }
    }

    val masked = IntArray(mask.count { it != 0.toByte() })
    var mc = 0
    for (i in 0 until total) if (mask[i] != 0.toByte()) masked[mc++] = i

    val omega = 1.15f
    repeat(passes) {
      for (k in 0 until mc) {
        val idx = masked[k]
        val x = idx % w
        val y = idx / w
        var rs = 0f; var gs = 0f; var bs = 0f; var c = 0f
        if (x > 0) { val n = idx - 1; rs += r[n]; gs += g[n]; bs += b[n]; c += 1f }
        if (x + 1 < w) { val n = idx + 1; rs += r[n]; gs += g[n]; bs += b[n]; c += 1f }
        if (y > 0) { val n = idx - w; rs += r[n]; gs += g[n]; bs += b[n]; c += 1f }
        if (y + 1 < h) { val n = idx + w; rs += r[n]; gs += g[n]; bs += b[n]; c += 1f }
        if (c > 0f) {
          val inv = 1f / c
          r[idx] = (r[idx] + omega * (rs * inv - r[idx])).coerceIn(0f, 255f)
          g[idx] = (g[idx] + omega * (gs * inv - g[idx])).coerceIn(0f, 255f)
          b[idx] = (b[idx] + omega * (bs * inv - b[idx])).coerceIn(0f, 255f)
        }
      }
    }
  }

  private fun estimateLowerPercentileBaseline(lum: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
    val er = max(2, radius / 2)
    val t = FloatArray(w * h)
    val out = FloatArray(w * h)
    for (y in 0 until h) {
      val row = y * w
      for (x in 0 until w) {
        var m = 255f
        for (xx in max(0, x - er)..min(w - 1, x + er)) {
          val v = lum[row + xx]; if (v < m) m = v
        }
        t[row + x] = m
      }
    }
    for (y in 0 until h) {
      for (x in 0 until w) {
        var m = 255f
        for (yy in max(0, y - er)..min(h - 1, y + er)) {
          val v = t[yy * w + x]; if (v < m) m = v
        }
        out[y * w + x] = m
      }
    }
    return estimateLocalMean(out, w, h, max(2, er))
  }

  private fun estimateUpperPercentileBaseline(lum: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
    val er = max(2, radius / 2)
    val t = FloatArray(w * h)
    val out = FloatArray(w * h)
    for (y in 0 until h) {
      val row = y * w
      for (x in 0 until w) {
        var m = 0f
        for (xx in max(0, x - er)..min(w - 1, x + er)) {
          val v = lum[row + xx]; if (v > m) m = v
        }
        t[row + x] = m
      }
    }
    for (y in 0 until h) {
      for (x in 0 until w) {
        var m = 0f
        for (yy in max(0, y - er)..min(h - 1, y + er)) {
          val v = t[yy * w + x]; if (v > m) m = v
        }
        out[y * w + x] = m
      }
    }
    return estimateLocalMean(out, w, h, max(2, er))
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

  private fun suppressSinglePixelNoise(alpha: FloatArray, w: Int, h: Int): FloatArray {
    val out = alpha.copyOf()
    for (y in 1 until h - 1) {
      val row = y * w
      for (x in 1 until w - 1) {
        val idx = row + x
        val a = alpha[idx]
        if (a <= 0f) continue
        var neighbors = 0
        for (dy in -1..1) {
          val nr = (y + dy) * w
          for (dx in -1..1) {
            if (dx == 0 && dy == 0) continue
            if (alpha[nr + x + dx] > 0.04f) neighbors++
          }
        }
        if (neighbors == 0) out[idx] = 0f
      }
    }
    return out
  }

  fun processBitmapPreview(
    source: Bitmap,
    regions: List<NormalizedRegion>,
    params: UnblendParams,
  ): Bitmap {
    val out = source.copy(Bitmap.Config.ARGB_8888, true)
    val w = out.width
    val h = out.height
    val pixels = IntArray(w * h)
    out.getPixels(pixels, 0, w, 0, 0, w, h)
    for (region in regions) {
      unblendRegionInPlace(pixels, w, h, region, params)
    }
    out.setPixels(pixels, 0, w, 0, 0, w, h)
    return out
  }
}
