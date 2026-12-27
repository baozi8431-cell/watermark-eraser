package com.example.ui

import android.graphics.Bitmap
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.model.CornerPreset
import com.example.model.NormalizedRegion
import com.example.model.RemovalMode
import com.example.model.WatermarkTone
import com.example.processing.MediaStoreHelper
import com.example.ui.components.CornerPresetRow
import com.example.ui.components.CropOverlay
import com.example.ui.components.ModeSelectorRow
import com.example.ui.components.PillBadge
import com.example.ui.components.ProcessingOverlay
import com.example.ui.components.UnblendControlsPanel
import com.example.ui.theme.CoralMask
import com.example.ui.theme.CoralMaskSoft
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun VideoEditorScreen(
  state: VideoEditorState,
  onBack: () -> Unit,
  onSeekPreview: (Long) -> Unit,
  onSelectMode: (RemovalMode) -> Unit,
  onUnblendStrengthChange: (Float) -> Unit,
  onWatermarkToneChange: (WatermarkTone) -> Unit,
  onTimeRangeChange: (Long, Long) -> Unit,
  onAddRegion: () -> Unit,
  onSelectRegion: (String?) -> Unit,
  onUpdateRegion: (NormalizedRegion) -> Unit,
  onRemoveRegion: (String) -> Unit,
  onApplyCornerPreset: (CornerPreset) -> Unit,
  onCropChange: (NormalizedRegion) -> Unit,
  onProcess: () -> Unit,
  onCancelProcessing: () -> Unit,
  onBackToEditor: () -> Unit,
  onSaveToGallery: () -> Unit,
) {
  val context = LocalContext.current
  var compareShowOriginal by remember { mutableStateOf(false) }

  BackHandler {
    if (state.processing.isProcessing) {
      onCancelProcessing()
    } else if (state.isShowingResult) {
      onBackToEditor()
    } else {
      onBack()
    }
  }

  Box(
    modifier =
      Modifier.fillMaxSize()
        .background(MaterialTheme.colorScheme.background)
        .statusBarsPadding()
        .navigationBarsPadding()
  ) {
    Column(modifier = Modifier.fillMaxSize()) {
      // Top Header
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("video_editor_back")) {
          Icon(
            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
            contentDescription = "返回工作台",
            tint = MaterialTheme.colorScheme.onBackground,
          )
        }
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = state.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          state.metadata?.let { meta ->
            Text(
              text =
                "${meta.width}×${meta.height} · ${MediaStoreHelper.formatDuration(meta.durationMs)} · ${meta.frameRate}fps",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        if (!state.isShowingResult && state.removalMode != RemovalMode.CROP) {
          IconButton(
            onClick = onAddRegion,
            modifier = Modifier.testTag("video_add_region_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.AddBox,
              contentDescription = "新增水印框",
              tint = MaterialTheme.colorScheme.primary,
            )
          }
        }
      }

      // Main Video Stage
      Box(
        modifier =
          Modifier.weight(1f)
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
      ) {
        if (state.isShowingResult && state.outputFile != null) {
          val playbackUri =
            if (compareShowOriginal && state.sourceUri != null) state.sourceUri
            else Uri.fromFile(state.outputFile)
          val ratio =
            state.metadata?.let { (it.width.toFloat() / it.height.coerceAtLeast(1)).coerceIn(0.56f, 1.9f) }
              ?: (16f / 9f)

          Box(contentAlignment = Alignment.Center) {
            AndroidView(
              factory = { ctx ->
                VideoView(ctx).apply {
                  val controller = MediaController(ctx)
                  controller.setAnchorView(this)
                  setMediaController(controller)
                  setOnPreparedListener { mp ->
                    mp.isLooping = true
                    start()
                  }
                }
              },
              update = { videoView ->
                if (videoView.tag != playbackUri.toString()) {
                  videoView.tag = playbackUri.toString()
                  videoView.setVideoURI(playbackUri)
                  videoView.start()
                }
              },
              modifier =
                Modifier.fillMaxWidth()
                  .aspectRatio(ratio)
                  .clip(RoundedCornerShape(16.dp))
                  .background(Color.Black),
            )
            PillBadge(
              text = if (compareShowOriginal) "原始视频" else "去水印后",
              containerColor =
                if (compareShowOriginal) Color.Black.copy(alpha = 0.7f)
                else MaterialTheme.colorScheme.primary,
              contentColor =
                if (compareShowOriginal) Color.White
                else MaterialTheme.colorScheme.onPrimary,
              modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
            )
          }
        } else {
          val frame = state.previewFrame
          if (frame != null) {
            VideoFrameMaskCanvas(
              frame = frame,
              removalMode = state.removalMode,
              regions = state.regions,
              selectedRegionId = state.selectedRegionId,
              crop = state.cropRegion,
              onSelectRegion = onSelectRegion,
              onUpdateRegion = onUpdateRegion,
              onRemoveRegion = onRemoveRegion,
              onCropChange = onCropChange,
            )
          }
        }
      }

      // Bottom Controls Surface
      Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth(),
      ) {
        if (state.isShowingResult) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              OutlinedButton(
                onClick = { compareShowOriginal = !compareShowOriginal },
                modifier = Modifier.weight(1f).height(48.dp).testTag("video_compare_toggle"),
              ) {
                Text(if (compareShowOriginal) "查看去水印后" else "对比原视频")
              }
              OutlinedButton(
                onClick = {
                  compareShowOriginal = false
                  onBackToEditor()
                },
                modifier = Modifier.weight(1f).height(48.dp).testTag("video_reedit_button"),
              ) {
                Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("重新调整")
              }
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              OutlinedButton(
                onClick = {
                  state.outputFile?.let { MediaStoreHelper.shareMediaFile(context, it, "video/mp4") }
                },
                modifier = Modifier.weight(0.9f).height(52.dp).testTag("video_share_button"),
                shape = RoundedCornerShape(16.dp),
              ) {
                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("分享")
              }
              Button(
                onClick = onSaveToGallery,
                modifier = Modifier.weight(1.4f).height(52.dp).testTag("video_save_button"),
                shape = RoundedCornerShape(16.dp),
              ) {
                Icon(
                  imageVector = if (state.isSavedToGallery) Icons.Outlined.Check else Icons.Outlined.SaveAlt,
                  contentDescription = null,
                  modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (state.isSavedToGallery) "已保存到相册" else "保存到相册")
              }
            }
          }
        } else {
          Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            // Mode selector
            ModeSelectorRow(
              selectedMode = state.removalMode,
              onSelectMode = onSelectMode,
            )

            // One-tap Corner Preset Row (左上+右下 / 左上 / 右下 / 右上 / 左下)
            if (state.removalMode != RemovalMode.CROP) {
              CornerPresetRow(onApplyPreset = onApplyCornerPreset)
            }

            if (state.removalMode == RemovalMode.TRUE_UNBLEND) {
              UnblendControlsPanel(
                strength = state.unblendStrength,
                tone = state.watermarkTone,
                onStrengthChange = onUnblendStrengthChange,
                onToneChange = onWatermarkToneChange,
              )
            }

            // Filmstrip Timeline Scrubber
            val durationMs = (state.metadata?.durationMs ?: 1000L).coerceAtLeast(100L)
            Column(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = "预览帧 ${MediaStoreHelper.formatDuration(state.currentPositionMs)}",
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                  text =
                    "生效区间 ${MediaStoreHelper.formatDuration(state.rangeStartMs)} – ${MediaStoreHelper.formatDuration(state.rangeEndMs)}",
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.primary,
                )
              }

              Box(
                modifier =
                  Modifier.fillMaxWidth()
                    .height(42.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
              ) {
                Row(modifier = Modifier.fillMaxSize()) {
                  state.filmstrip.forEach { thumb ->
                    Image(
                      bitmap = thumb.asImageBitmap(),
                      contentDescription = null,
                      contentScale = ContentScale.Crop,
                      modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                  }
                }
                val progressFrac = (state.currentPositionMs.toFloat() / durationMs).coerceIn(0f, 1f)
                val startFrac = (state.rangeStartMs.toFloat() / durationMs).coerceIn(0f, 1f)
                val endFrac = (state.rangeEndMs.toFloat() / durationMs).coerceIn(startFrac, 1f)
                Canvas(modifier = Modifier.fillMaxSize()) {
                  // Dim inactive timeline ranges
                  if (startFrac > 0f) {
                    drawRect(Color.Black.copy(alpha = 0.62f), Offset.Zero, Size(size.width * startFrac, size.height))
                  }
                  if (endFrac < 1f) {
                    drawRect(
                      Color.Black.copy(alpha = 0.62f),
                      Offset(size.width * endFrac, 0f),
                      Size(size.width * (1f - endFrac), size.height),
                    )
                  }
                  val px = size.width * progressFrac
                  drawLine(Color.White, Offset(px, 0f), Offset(px, size.height), strokeWidth = 5f)
                }
              }

              Slider(
                value = state.currentPositionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                onValueChange = { onSeekPreview(it.toLong()) },
                valueRange = 0f..durationMs.toFloat(),
                modifier = Modifier.fillMaxWidth().height(28.dp),
              )

              if (state.removalMode != RemovalMode.CROP && durationMs > 400L) {
                RangeSlider(
                  value =
                    state.rangeStartMs.toFloat().coerceIn(0f, durationMs.toFloat())..state.rangeEndMs
                      .toFloat()
                      .coerceIn(state.rangeStartMs.toFloat(), durationMs.toFloat()),
                  onValueChange = { range ->
                    onTimeRangeChange(range.start.toLong(), range.endInclusive.toLong())
                  },
                  valueRange = 0f..durationMs.toFloat(),
                  modifier = Modifier.fillMaxWidth().height(28.dp),
                )
              }
            }

            // Hint + Region count
            if (state.removalMode != RemovalMode.CROP) {
              Text(
                text = "拖动选框移动位置，拖拽右下角缩放大小 · 当前 ${state.regions.size} 个水印框",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 18.dp),
              )
            }

            // Primary Export Action
            Button(
              onClick = onProcess,
              modifier =
                Modifier.fillMaxWidth()
                  .padding(horizontal = 16.dp)
                  .height(52.dp)
                  .testTag("apply_video_removal_button"),
              shape = RoundedCornerShape(16.dp),
            ) {
              Icon(
                imageVector = Icons.Outlined.AutoFixHigh,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text =
                  if (state.removalMode == RemovalMode.CROP) "裁剪并导出 MP4"
                  else "逐帧${state.removalMode.label}并导出",
                style = MaterialTheme.typography.titleMedium,
              )
            }
          }
        }
      }
    }

    ProcessingOverlay(
      status = state.processing,
      onCancel = onCancelProcessing,
    )
  }
}

@Composable
private fun VideoFrameMaskCanvas(
  frame: Bitmap,
  removalMode: RemovalMode,
  regions: List<NormalizedRegion>,
  selectedRegionId: String?,
  crop: NormalizedRegion,
  onSelectRegion: (String?) -> Unit,
  onUpdateRegion: (NormalizedRegion) -> Unit,
  onRemoveRegion: (String) -> Unit,
  onCropChange: (NormalizedRegion) -> Unit,
) {
  val density = LocalDensity.current
  val primaryColor = MaterialTheme.colorScheme.primary

  BoxWithConstraints(
    modifier = Modifier.fillMaxSize(),
    contentAlignment = Alignment.Center,
  ) {
    val maxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
    val maxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
    val imgRatio = frame.width.toFloat() / frame.height.coerceAtLeast(1)
    val fittedW: Float
    val fittedH: Float
    if (maxW / maxH > imgRatio) {
      fittedH = maxH
      fittedW = maxH * imgRatio
    } else {
      fittedW = maxW
      fittedH = maxW / imgRatio
    }
    val wDp = with(density) { fittedW.toDp() }
    val hDp = with(density) { fittedH.toDp() }

    Box(
      modifier =
        Modifier.size(wDp, hDp)
          .clip(RoundedCornerShape(16.dp))
          .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
    ) {
      Image(
        bitmap = frame.asImageBitmap(),
        contentDescription = "视频预览帧",
        contentScale = ContentScale.FillBounds,
        modifier = Modifier.fillMaxSize(),
      )

      if (removalMode == RemovalMode.CROP) {
        CropOverlay(crop = crop, onCropChange = onCropChange)
      } else {
        Canvas(
          modifier =
            Modifier.fillMaxSize()
              .pointerInput(regions) {
                detectTapGestures { pos ->
                  val nx = pos.x / size.width
                  val ny = pos.y / size.height
                  val hit =
                    regions.lastOrNull { r ->
                      nx in r.left..r.right && ny in r.top..r.bottom
                    }
                  onSelectRegion(hit?.id)
                }
              }
              .pointerInput(regions, selectedRegionId) {
                var activeId: String? = null
                var dragMode = ""
                detectDragGestures(
                  onDragStart = { start ->
                    val nx = (start.x / size.width).coerceIn(0f, 1f)
                    val ny = (start.y / size.height).coerceIn(0f, 1f)
                    // Check corner resize first on any box
                    val hit =
                      regions.lastOrNull { r ->
                        nx in (r.left - 0.05f)..(r.right + 0.05f) &&
                          ny in (r.top - 0.05f)..(r.bottom + 0.05f)
                      }
                    activeId = hit?.id
                    if (hit != null) {
                      onSelectRegion(hit.id)
                      val nearR = abs(nx - hit.right) < 0.07f
                      val nearB = abs(ny - hit.bottom) < 0.08f
                      val nearL = abs(nx - hit.left) < 0.07f
                      val nearT = abs(ny - hit.top) < 0.08f
                      dragMode =
                        when {
                          nearR && nearB -> "BR"
                          nearL && nearT -> "TL"
                          nearR -> "R"
                          nearL -> "L"
                          nearB -> "B"
                          nearT -> "T"
                          else -> "MOVE"
                        }
                    } else {
                      dragMode = ""
                    }
                  },
                  onDrag = { change, dragAmount ->
                    val targetId = activeId ?: return@detectDragGestures
                    val current = regions.firstOrNull { it.id == targetId } ?: return@detectDragGestures
                    change.consume()
                    val dx = dragAmount.x / size.width.coerceAtLeast(1)
                    val dy = dragAmount.y / size.height.coerceAtLeast(1)
                    val minW = 0.08f
                    val minH = 0.05f
                    val next =
                      when (dragMode) {
                        "MOVE" -> {
                          val nl = (current.left + dx).coerceIn(0f, 1f - current.width)
                          val nt = (current.top + dy).coerceIn(0f, 1f - current.height)
                          current.copy(left = nl, top = nt, right = nl + current.width, bottom = nt + current.height)
                        }
                        "BR" ->
                          current.copy(
                            right = (current.right + dx).coerceIn(current.left + minW, 1f),
                            bottom = (current.bottom + dy).coerceIn(current.top + minH, 1f),
                          )
                        "TL" ->
                          current.copy(
                            left = (current.left + dx).coerceIn(0f, current.right - minW),
                            top = (current.top + dy).coerceIn(0f, current.bottom - minH),
                          )
                        "R" -> current.copy(right = (current.right + dx).coerceIn(current.left + minW, 1f))
                        "L" -> current.copy(left = (current.left + dx).coerceIn(0f, current.right - minW))
                        "B" -> current.copy(bottom = (current.bottom + dy).coerceIn(current.top + minH, 1f))
                        "T" -> current.copy(top = (current.top + dy).coerceIn(0f, current.bottom - minH))
                        else -> current
                      }
                    onUpdateRegion(next)
                  },
                )
              }
        ) {
          val w = size.width
          val h = size.height
          regions.forEach { region ->
            val r = region.normalized()
            val selected = r.id == selectedRegionId
            val strokeColor = if (selected) primaryColor else CoralMask
            drawRect(
              color = CoralMaskSoft,
              topLeft = Offset(r.left * w, r.top * h),
              size = Size(r.width * w, r.height * h),
            )
            drawRect(
              color = strokeColor,
              topLeft = Offset(r.left * w, r.top * h),
              size = Size(r.width * w, r.height * h),
              style = Stroke(width = if (selected) 4f else 2.5f),
            )
            // Bold resize handle at bottom-right corner
            val hx = r.right * w
            val hy = r.bottom * h
            drawCircle(color = strokeColor, radius = 10f, center = Offset(hx, hy))
            drawCircle(color = Color.White, radius = 4.5f, center = Offset(hx, hy))
            // Corner tick hints
            drawLine(strokeColor, Offset(r.left * w, r.top * h), Offset(r.left * w + 18f, r.top * h), 6f, StrokeCap.Round)
            drawLine(strokeColor, Offset(r.left * w, r.top * h), Offset(r.left * w, r.top * h + 18f), 6f, StrokeCap.Round)
          }
        }

        // Delete button chips for each watermark region
        regions.forEach { region ->
          val r = region.normalized()
          val xPx = (r.right * fittedW).roundToInt() - with(density) { 24.dp.roundToPx() }
          val yPx = (r.top * fittedH).roundToInt() - with(density) { 24.dp.roundToPx() }
          Box(
            modifier =
              Modifier.offset {
                  IntOffset(
                    xPx.coerceIn(0, (fittedW - 48f).roundToInt().coerceAtLeast(0)),
                    yPx.coerceIn(0, (fittedH - 48f).roundToInt().coerceAtLeast(0)),
                  )
                }
                .size(48.dp)
                .clickable { onRemoveRegion(region.id) },
            contentAlignment = Alignment.Center,
          ) {
            Surface(shape = CircleShape, color = CoralMask, modifier = Modifier.size(22.dp)) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  imageVector = Icons.Outlined.Close,
                  contentDescription = "移除水印框",
                  tint = Color.White,
                  modifier = Modifier.size(14.dp),
                )
              }
            }
          }
        }
      }
    }
  }
}
