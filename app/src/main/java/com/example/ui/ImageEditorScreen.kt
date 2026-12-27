package com.example.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.model.BrushStroke
import com.example.model.CornerPreset
import com.example.model.ImageTool
import com.example.model.NormalizedPoint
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
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun ImageEditorScreen(
  state: ImageEditorState,
  onBack: () -> Unit,
  onSelectTool: (ImageTool) -> Unit,
  onSelectMode: (RemovalMode) -> Unit,
  onUnblendStrengthChange: (Float) -> Unit,
  onWatermarkToneChange: (WatermarkTone) -> Unit,
  onBrushSizeChange: (Float) -> Unit,
  onAddStroke: (BrushStroke) -> Unit,
  onAddRegion: (NormalizedRegion) -> Unit,
  onRemoveRegion: (String) -> Unit,
  onApplyCornerPreset: (CornerPreset) -> Unit,
  onCropChange: (NormalizedRegion) -> Unit,
  onUndo: () -> Unit,
  onRedo: () -> Unit,
  onClearMask: () -> Unit,
  onComparePositionChange: (Float) -> Unit,
  onProcess: () -> Unit,
  onCancelProcessing: () -> Unit,
  onBackToMask: () -> Unit,
  onContinueEditing: () -> Unit,
  onSaveToGallery: () -> Unit,
) {
  val context = LocalContext.current

  BackHandler {
    if (state.processing.isProcessing) {
      onCancelProcessing()
    } else if (state.isShowingResult) {
      onBackToMask()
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
      // Top Editor Bar
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("image_editor_back")) {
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
          val bmp = state.resultBitmap.takeIf { state.isShowingResult } ?: state.originalBitmap
          if (bmp != null) {
            Text(
              text = "${bmp.width} × ${bmp.height} px",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        if (!state.isShowingResult) {
          IconButton(
            onClick = onUndo,
            enabled = state.strokes.isNotEmpty() || state.regions.isNotEmpty(),
            modifier = Modifier.testTag("image_undo_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Outlined.Undo,
              contentDescription = "撤销",
            )
          }
          IconButton(
            onClick = onRedo,
            enabled = state.redoStrokes.isNotEmpty(),
            modifier = Modifier.testTag("image_redo_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Outlined.Redo,
              contentDescription = "重做",
            )
          }
          IconButton(
            onClick = onClearMask,
            enabled = state.hasMask,
            modifier = Modifier.testTag("image_clear_mask_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.DeleteOutline,
              contentDescription = "清空选区",
            )
          }
        }
      }

      // Main Darkroom Canvas
      Box(
        modifier =
          Modifier.weight(1f)
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
      ) {
        val original = state.originalBitmap
        val result = state.resultBitmap
        if (original != null) {
          if (state.isShowingResult && result != null) {
            if (state.removalMode == RemovalMode.CROP) {
              // Cropped image changed aspect ratio, display cleaned result cleanly
              Image(
                bitmap = result.asImageBitmap(),
                contentDescription = "裁剪后的无水印图片",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)),
              )
            } else {
              ImageCompareCanvas(
                before = original,
                after = result,
                split = state.comparePosition,
                onSplitChange = onComparePositionChange,
              )
            }
          } else {
            ImageMaskCanvas(
              bitmap = original,
              tool = state.activeTool,
              brushSizeNormalized = state.brushSizeNormalized,
              strokes = state.strokes,
              regions = state.regions,
              crop = state.cropRegion,
              onAddStroke = onAddStroke,
              onAddRegion = onAddRegion,
              onRemoveRegion = onRemoveRegion,
              onCropChange = onCropChange,
            )
          }
        }
      }

      // Bottom Controls Panel
      Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth(),
      ) {
        if (state.isShowingResult) {
          ResultControlsPanel(
            isSaved = state.isSavedToGallery,
            onBackToMask = onBackToMask,
            onContinueEditing = onContinueEditing,
            onShare = {
              state.savedOutputFile?.let { f ->
                val mime = if (f.extension.equals("png", true)) "image/png" else "image/jpeg"
                MediaStoreHelper.shareMediaFile(context, f, mime)
              }
            },
            onSave = onSaveToGallery,
          )
        } else {
          Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            // Mode Selector Row
            ModeSelectorRow(
              selectedMode = state.removalMode,
              onSelectMode = onSelectMode,
            )

            // One-tap Corner Preset Row (AI生成 top-left + 即梦AI bottom-right, etc.)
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

            // Tool Bar (Brush / Eraser / Box / Crop)
            if (state.removalMode != RemovalMode.CROP) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                ToolChip(
                  label = "画笔",
                  icon = Icons.Outlined.Brush,
                  selected = state.activeTool == ImageTool.BRUSH,
                  testTag = "tool_brush",
                  onClick = { onSelectTool(ImageTool.BRUSH) },
                  modifier = Modifier.weight(1f),
                )
                ToolChip(
                  label = "橡皮",
                  icon = Icons.Outlined.CleaningServices,
                  selected = state.activeTool == ImageTool.ERASER,
                  testTag = "tool_eraser",
                  onClick = { onSelectTool(ImageTool.ERASER) },
                  modifier = Modifier.weight(1f),
                )
                ToolChip(
                  label = "框选",
                  icon = Icons.Outlined.CropFree,
                  selected = state.activeTool == ImageTool.BOX,
                  testTag = "tool_box",
                  onClick = { onSelectTool(ImageTool.BOX) },
                  modifier = Modifier.weight(1f),
                )
                ToolChip(
                  label = "裁剪",
                  icon = Icons.Outlined.Crop,
                  selected = state.activeTool == ImageTool.CROP,
                  testTag = "tool_crop",
                  onClick = { onSelectTool(ImageTool.CROP) },
                  modifier = Modifier.weight(1f),
                )
              }
            }

            // Brush size slider when drawing
            if (
              state.removalMode != RemovalMode.CROP &&
                (state.activeTool == ImageTool.BRUSH || state.activeTool == ImageTool.ERASER)
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                Text(
                  text = "笔刷大小",
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(
                  value = state.brushSizeNormalized,
                  onValueChange = onBrushSizeChange,
                  valueRange = 0.015f..0.095f,
                  modifier = Modifier.weight(1f),
                )
                Box(
                  modifier = Modifier.size(34.dp),
                  contentAlignment = Alignment.Center,
                ) {
                  val previewDp = (state.brushSizeNormalized * 320f).coerceIn(8f, 30f).dp
                  Box(
                    modifier =
                      Modifier.size(previewDp)
                        .clip(CircleShape)
                        .background(
                          if (state.activeTool == ImageTool.ERASER) MaterialTheme.colorScheme.onSurfaceVariant
                          else CoralMask
                        )
                  )
                }
              }
            } else if (state.activeTool == ImageTool.BOX && state.regions.isNotEmpty()) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = "已框选 ${state.regions.size} 处水印，可在画面上继续拖拽添加",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }

            // Primary Action CTA
            Button(
              onClick = onProcess,
              modifier =
                Modifier.fillMaxWidth()
                  .padding(horizontal = 16.dp)
                  .height(52.dp)
                  .testTag("apply_image_removal_button"),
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
                  if (state.removalMode == RemovalMode.CROP) "应用裁剪导出"
                  else "开始${state.removalMode.label}",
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
private fun ImageMaskCanvas(
  bitmap: Bitmap,
  tool: ImageTool,
  brushSizeNormalized: Float,
  strokes: List<BrushStroke>,
  regions: List<NormalizedRegion>,
  crop: NormalizedRegion,
  onAddStroke: (BrushStroke) -> Unit,
  onAddRegion: (NormalizedRegion) -> Unit,
  onRemoveRegion: (String) -> Unit,
  onCropChange: (NormalizedRegion) -> Unit,
) {
  val density = LocalDensity.current
  val currentPoints = remember { mutableStateListOf<NormalizedPoint>() }
  var draftBox by remember { mutableStateOf<NormalizedRegion?>(null) }
  val accentColor = MaterialTheme.colorScheme.primary

  BoxWithConstraints(
    modifier = Modifier.fillMaxSize(),
    contentAlignment = Alignment.Center,
  ) {
    val maxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
    val maxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
    val imgRatio = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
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
        bitmap = bitmap.asImageBitmap(),
        contentDescription = "待去水印原图",
        contentScale = ContentScale.FillBounds,
        modifier = Modifier.fillMaxSize(),
      )

      // Translucent Mask Layer (with eraser BlendMode.Clear support)
      Canvas(
        modifier =
          Modifier.fillMaxSize()
            .graphicsLayer(alpha = 0.99f)
            .pointerInput(tool, brushSizeNormalized) {
              if (tool == ImageTool.BRUSH || tool == ImageTool.ERASER) {
                detectDragGestures(
                  onDragStart = { offset ->
                    currentPoints.clear()
                    currentPoints.add(
                      NormalizedPoint(
                        (offset.x / size.width).coerceIn(0f, 1f),
                        (offset.y / size.height).coerceIn(0f, 1f),
                      )
                    )
                  },
                  onDrag = { change, _ ->
                    change.consume()
                    currentPoints.add(
                      NormalizedPoint(
                        (change.position.x / size.width).coerceIn(0f, 1f),
                        (change.position.y / size.height).coerceIn(0f, 1f),
                      )
                    )
                  },
                  onDragEnd = {
                    if (currentPoints.isNotEmpty()) {
                      onAddStroke(
                        BrushStroke(
                          points = currentPoints.toList(),
                          radiusNormalized = brushSizeNormalized,
                          isEraser = tool == ImageTool.ERASER,
                        )
                      )
                    }
                    currentPoints.clear()
                  },
                  onDragCancel = { currentPoints.clear() },
                )
              } else if (tool == ImageTool.BOX) {
                var startPt = Offset.Zero
                detectDragGestures(
                  onDragStart = { offset ->
                    startPt = offset
                    val nx = (offset.x / size.width).coerceIn(0f, 1f)
                    val ny = (offset.y / size.height).coerceIn(0f, 1f)
                    draftBox = NormalizedRegion(left = nx, top = ny, right = nx, bottom = ny)
                  },
                  onDrag = { change, _ ->
                    change.consume()
                    val sx = (startPt.x / size.width).coerceIn(0f, 1f)
                    val sy = (startPt.y / size.height).coerceIn(0f, 1f)
                    val ex = (change.position.x / size.width).coerceIn(0f, 1f)
                    val ey = (change.position.y / size.height).coerceIn(0f, 1f)
                    draftBox =
                      NormalizedRegion(
                        left = minOf(sx, ex),
                        top = minOf(sy, ey),
                        right = maxOf(sx, ex),
                        bottom = maxOf(sy, ey),
                      )
                  },
                  onDragEnd = {
                    draftBox?.let { if (it.isValid()) onAddRegion(it) }
                    draftBox = null
                  },
                  onDragCancel = { draftBox = null },
                )
              }
            }
      ) {
        val w = size.width
        val h = size.height
        val minDim = min(w, h)

        // Render saved rectangular regions
        regions.forEach { region ->
          val r = region.normalized()
          drawRect(
            color = CoralMaskSoft,
            topLeft = Offset(r.left * w, r.top * h),
            size = Size(r.width * w, r.height * h),
          )
          drawRect(
            color = CoralMask,
            topLeft = Offset(r.left * w, r.top * h),
            size = Size(r.width * w, r.height * h),
            style = Stroke(width = 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))),
          )
        }

        // Render saved brush/eraser strokes
        strokes.forEach { stroke ->
          drawStroke(stroke, w, h, minDim)
        }

        // Render active drag stroke
        if (currentPoints.isNotEmpty()) {
          drawStroke(
            BrushStroke(
              points = currentPoints,
              radiusNormalized = brushSizeNormalized,
              isEraser = tool == ImageTool.ERASER,
            ),
            w,
            h,
            minDim,
          )
        }

        // Render active draft box
        draftBox?.let { d ->
          drawRect(
            color = CoralMaskSoft,
            topLeft = Offset(d.left * w, d.top * h),
            size = Size(d.width * w, d.height * h),
          )
          drawRect(
            color = accentColor,
            topLeft = Offset(d.left * w, d.top * h),
            size = Size(d.width * w, d.height * h),
            style = Stroke(width = 3.5f),
          )
        }
      }

      // Remove buttons on existing rectangle regions (visible when not cropping)
      if (tool != ImageTool.CROP) {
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
            Surface(
              shape = CircleShape,
              color = CoralMask,
              modifier = Modifier.size(22.dp),
            ) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  imageVector = Icons.Outlined.Close,
                  contentDescription = "移除选框",
                  tint = Color.White,
                  modifier = Modifier.size(14.dp),
                )
              }
            }
          }
        }
      }

      // Crop overlay when crop tool active
      if (tool == ImageTool.CROP) {
        CropOverlay(crop = crop, onCropChange = onCropChange)
      }
    }
  }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawStroke(
  stroke: BrushStroke,
  w: Float,
  h: Float,
  minDim: Float,
) {
  val strokeWidth = (stroke.radiusNormalized * minDim * 2f).coerceAtLeast(6f)
  val mode = if (stroke.isEraser) BlendMode.Clear else BlendMode.SrcOver
  val color = if (stroke.isEraser) Color.Transparent else CoralMask.copy(alpha = 0.56f)

  if (stroke.points.size == 1) {
    val p = stroke.points.first()
    drawCircle(
      color = color,
      radius = strokeWidth * 0.5f,
      center = Offset(p.x * w, p.y * h),
      blendMode = mode,
    )
  } else {
    val path = Path()
    val first = stroke.points.first()
    path.moveTo(first.x * w, first.y * h)
    for (i in 1 until stroke.points.size) {
      val prev = stroke.points[i - 1]
      val curr = stroke.points[i]
      path.quadraticTo(
        prev.x * w,
        prev.y * h,
        ((prev.x + curr.x) * 0.5f) * w,
        ((prev.y + curr.y) * 0.5f) * h,
      )
    }
    val last = stroke.points.last()
    path.lineTo(last.x * w, last.y * h)
    drawPath(
      path = path,
      color = color,
      style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
      blendMode = mode,
    )
  }
}

@Composable
private fun ImageCompareCanvas(
  before: Bitmap,
  after: Bitmap,
  split: Float,
  onSplitChange: (Float) -> Unit,
) {
  var widthPx by remember { mutableFloatStateOf(1f) }
  val density = LocalDensity.current

  BoxWithConstraints(
    modifier = Modifier.fillMaxSize(),
    contentAlignment = Alignment.Center,
  ) {
    val maxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
    val maxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
    val imgRatio = before.width.toFloat() / before.height.coerceAtLeast(1)
    val fittedW: Float
    val fittedH: Float
    if (maxW / maxH > imgRatio) {
      fittedH = maxH
      fittedW = maxH * imgRatio
    } else {
      fittedW = maxW
      fittedH = maxW / imgRatio
    }
    widthPx = fittedW.coerceAtLeast(1f)
    val wDp = with(density) { fittedW.toDp() }
    val hDp = with(density) { fittedH.toDp() }

    Box(
      modifier =
        Modifier.size(wDp, hDp)
          .clip(RoundedCornerShape(16.dp))
          .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
          .pointerInput(Unit) {
            detectHorizontalDragGestures { change, dragAmount ->
              change.consume()
              onSplitChange(split + dragAmount / widthPx)
            }
          }
    ) {
      // Base: cleaned image
      Image(
        bitmap = after.asImageBitmap(),
        contentDescription = "去水印后图片",
        contentScale = ContentScale.FillBounds,
        modifier = Modifier.fillMaxSize(),
      )

      // Left clipped overlay: original image
      Image(
        bitmap = before.asImageBitmap(),
        contentDescription = "原始图片",
        contentScale = ContentScale.FillBounds,
        modifier =
          Modifier.fillMaxSize().drawWithContent {
            clipRect(right = size.width * split) {
              this@drawWithContent.drawContent()
            }
          },
      )

      // Split Line & Handle
      Box(
        modifier =
          Modifier.fillMaxHeight()
            .width(2.dp)
            .offset { IntOffset((fittedW * split).roundToInt(), 0) }
            .background(Color.White)
      )
      Surface(
        modifier =
          Modifier.align(Alignment.CenterStart)
            .offset { IntOffset((fittedW * split).roundToInt() - 18.dp.roundToPx(), 0) }
            .size(36.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary,
        shadowElevation = 6.dp,
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            imageVector = Icons.Outlined.CompareArrows,
            contentDescription = "左右拖动对比",
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(18.dp),
          )
        }
      }

      PillBadge(
        text = "原图",
        containerColor = Color.Black.copy(alpha = 0.65f),
        contentColor = Color.White,
        modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
      )
      PillBadge(
        text = "去水印后",
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
      )
    }
  }
}

@Composable
private fun ToolChip(
  label: String,
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  selected: Boolean,
  testTag: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val bg =
    if (selected) MaterialTheme.colorScheme.surfaceContainerHighest
    else MaterialTheme.colorScheme.surfaceContainer
  val fg =
    if (selected) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.onSurfaceVariant

  Surface(
    modifier =
      modifier
        .testTag(testTag)
        .clip(RoundedCornerShape(14.dp))
        .border(
          width = 1.dp,
          color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
          shape = RoundedCornerShape(14.dp),
        )
        .clickable(onClick = onClick),
    color = bg,
    shape = RoundedCornerShape(14.dp),
  ) {
    Column(
      modifier = Modifier.height(52.dp).padding(vertical = 4.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      Icon(imageVector = icon, contentDescription = label, tint = fg, modifier = Modifier.size(20.dp))
      Spacer(modifier = Modifier.height(2.dp))
      Text(text = label, style = MaterialTheme.typography.labelSmall, color = fg)
    }
  }
}

@Composable
private fun ResultControlsPanel(
  isSaved: Boolean,
  onBackToMask: () -> Unit,
  onContinueEditing: () -> Unit,
  onShare: () -> Unit,
  onSave: () -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      OutlinedButton(
        onClick = onBackToMask,
        modifier = Modifier.weight(1f).height(48.dp).testTag("image_remask_button"),
      ) {
        Text("重调选区")
      }
      OutlinedButton(
        onClick = onContinueEditing,
        modifier = Modifier.weight(1f).height(48.dp).testTag("image_continue_edit_button"),
      ) {
        Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(4.dp))
        Text("继续精修")
      }
    }
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      OutlinedButton(
        onClick = onShare,
        modifier = Modifier.weight(0.9f).height(52.dp).testTag("image_share_button"),
        shape = RoundedCornerShape(16.dp),
      ) {
        Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text("分享")
      }
      Button(
        onClick = onSave,
        modifier = Modifier.weight(1.4f).height(52.dp).testTag("image_save_button"),
        shape = RoundedCornerShape(16.dp),
      ) {
        Icon(
          imageVector = if (isSaved) Icons.Outlined.Check else Icons.Outlined.SaveAlt,
          contentDescription = null,
          modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(if (isSaved) "已保存到相册" else "保存到相册")
      }
    }
  }
}
