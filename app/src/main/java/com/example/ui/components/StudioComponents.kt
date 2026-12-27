package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.LayersClear
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.CornerPreset
import com.example.model.NormalizedRegion
import com.example.model.ProcessingStatus
import com.example.model.RemovalMode
import com.example.model.WatermarkTone
import kotlin.math.abs

fun RemovalMode.icon(): ImageVector =
  when (this) {
    RemovalMode.TRUE_UNBLEND -> Icons.Outlined.LayersClear
    RemovalMode.SMART_LOGO -> Icons.Outlined.AutoAwesome
    RemovalMode.SMART_INPAINT -> Icons.Outlined.AutoFixHigh
    RemovalMode.SOFT_BLUR -> Icons.Outlined.BlurOn
    RemovalMode.MOSAIC -> Icons.Outlined.GridOn
    RemovalMode.CROP -> Icons.Outlined.Crop
  }

@Composable
fun UnblendControlsPanel(
  strength: Float,
  tone: WatermarkTone,
  onStrengthChange: (Float) -> Unit,
  onToneChange: (WatermarkTone) -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      WatermarkTone.entries.forEach { t ->
        FilterChip(
          selected = t == tone,
          onClick = { onToneChange(t) },
          label = { Text(t.label, style = MaterialTheme.typography.labelMedium) },
          colors =
            FilterChipDefaults.filterChipColors(
              selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
              selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
          modifier = Modifier.testTag("unblend_tone_${t.name.lowercase()}"),
        )
      }
      Spacer(modifier = Modifier.weight(1f))
      Text(
        text = "去印 ${(strength * 100).toInt()}%",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
      )
    }
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(
        text = "强度",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Slider(
        value = strength,
        onValueChange = onStrengthChange,
        valueRange = 0.45f..1.45f,
        modifier = Modifier.weight(1f).height(28.dp).testTag("unblend_strength_slider"),
      )
    }
  }
}

@Composable
fun CornerPresetRow(
  onApplyPreset: (CornerPreset) -> Unit,
  modifier: Modifier = Modifier,
) {
  val presets =
    listOf(
      CornerPreset.BOTH_DIAG,
      CornerPreset.TOP_LEFT,
      CornerPreset.BOTTOM_RIGHT,
      CornerPreset.TOP_RIGHT,
      CornerPreset.BOTTOM_LEFT,
    )
  LazyRow(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    contentPadding = PaddingValues(horizontal = 16.dp),
  ) {
    items(presets, key = { it.name }) { preset ->
      val highlight = preset == CornerPreset.BOTH_DIAG
      Surface(
        modifier =
          Modifier.testTag("corner_preset_${preset.name.lowercase()}")
            .clip(RoundedCornerShape(12.dp))
            .border(
              1.dp,
              if (highlight) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant,
              RoundedCornerShape(12.dp),
            )
            .clickable { onApplyPreset(preset) },
        color =
          if (highlight) MaterialTheme.colorScheme.secondaryContainer
          else MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
      ) {
        Row(
          modifier = Modifier.height(48.dp).padding(horizontal = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          Icon(
            imageVector = if (highlight) Icons.Outlined.SelectAll else Icons.Outlined.Crop,
            contentDescription = preset.label,
            tint =
              if (highlight) MaterialTheme.colorScheme.onSecondaryContainer
              else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = preset.label,
            style = MaterialTheme.typography.labelLarge,
            color =
              if (highlight) MaterialTheme.colorScheme.onSecondaryContainer
              else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
          )
        }
      }
    }
  }
}

@Composable
fun ModeSelectorRow(
  selectedMode: RemovalMode,
  onSelectMode: (RemovalMode) -> Unit,
  modifier: Modifier = Modifier,
) {
  LazyRow(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    contentPadding = PaddingValues(horizontal = 16.dp),
  ) {
    items(RemovalMode.entries, key = { it.name }) { mode ->
      val isSelected = mode == selectedMode
      val bg =
        if (isSelected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh
      val fg =
        if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
        else MaterialTheme.colorScheme.onSurfaceVariant
      val borderColor =
        if (isSelected) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.outlineVariant

      Surface(
        modifier =
          Modifier.testTag("mode_${mode.name.lowercase()}")
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable { onSelectMode(mode) },
        color = bg,
        shape = RoundedCornerShape(14.dp),
      ) {
        Row(
          modifier = Modifier.height(48.dp).padding(horizontal = 14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = mode.icon(),
            contentDescription = mode.label,
            tint = fg,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = mode.label,
            style = MaterialTheme.typography.labelLarge,
            color = fg,
            maxLines = 1,
          )
        }
      }
    }
  }
}

@Composable
fun ProcessingOverlay(
  status: ProcessingStatus,
  onCancel: () -> Unit,
  modifier: Modifier = Modifier,
) {
  if (!status.isProcessing) return
  Box(
    modifier =
      modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.84f))
        .clickable(enabled = false) {},
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      modifier = Modifier.padding(horizontal = 32.dp).fillMaxWidth(),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      shape = RoundedCornerShape(24.dp),
      tonalElevation = 6.dp,
    ) {
      Column(
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Box(contentAlignment = Alignment.Center) {
          CircularProgressIndicator(
            progress = { status.progress.coerceIn(0.05f, 1f) },
            modifier = Modifier.size(56.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.outlineVariant,
            strokeWidth = 4.dp,
            strokeCap = StrokeCap.Round,
          )
          Text(
            text = "${(status.progress * 100).toInt().coerceIn(0, 100)}%",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
          text = status.label.ifBlank { "正在处理..." },
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(12.dp))
        LinearProgressIndicator(
          progress = { status.progress.coerceIn(0f, 1f) },
          modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
          color = MaterialTheme.colorScheme.primary,
          trackColor = MaterialTheme.colorScheme.outlineVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))
        TextButton(
          onClick = onCancel,
          colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
          modifier = Modifier.testTag("cancel_processing_button"),
        ) {
          Text(text = "取消处理", style = MaterialTheme.typography.labelLarge)
        }
      }
    }
  }
}

/** Interactive 4-edge/corner crop rectangle overlay mapped over normalized image/video frame. */
@Composable
fun CropOverlay(
  crop: NormalizedRegion,
  onCropChange: (NormalizedRegion) -> Unit,
  modifier: Modifier = Modifier,
) {
  val accentColor = MaterialTheme.colorScheme.primary
  val scrimColor = Color.Black.copy(alpha = 0.62f)
  val gridColor = Color.White.copy(alpha = 0.36f)

  Canvas(
    modifier =
      modifier.fillMaxSize().pointerInput(crop) {
        var dragTarget = ""
        detectDragGestures(
          onDragStart = { start ->
            val nx = (start.x / size.width).coerceIn(0f, 1f)
            val ny = (start.y / size.height).coerceIn(0f, 1f)
            val dL = abs(nx - crop.left)
            val dR = abs(nx - crop.right)
            val dT = abs(ny - crop.top)
            val dB = abs(ny - crop.bottom)
            val threshold = 0.14f
            dragTarget =
              buildString {
                if (dT < threshold) append('T') else if (dB < threshold) append('B')
                if (dL < threshold) append('L') else if (dR < threshold) append('R')
              }.ifEmpty { "MOVE" }
          },
          onDrag = { change, dragAmount ->
            change.consume()
            val dx = dragAmount.x / size.width.coerceAtLeast(1)
            val dy = dragAmount.y / size.height.coerceAtLeast(1)
            val minSpan = 0.25f
            val updated =
              if (dragTarget == "MOVE") {
                val w = crop.width
                val h = crop.height
                val nl = (crop.left + dx).coerceIn(0f, 1f - w)
                val nt = (crop.top + dy).coerceIn(0f, 1f - h)
                crop.copy(left = nl, top = nt, right = nl + w, bottom = nt + h)
              } else {
                var l = crop.left
                var r = crop.right
                var t = crop.top
                var b = crop.bottom
                if ('L' in dragTarget) l = (l + dx).coerceIn(0f, r - minSpan)
                if ('R' in dragTarget) r = (r + dx).coerceIn(l + minSpan, 1f)
                if ('T' in dragTarget) t = (t + dy).coerceIn(0f, b - minSpan)
                if ('B' in dragTarget) b = (b + dy).coerceIn(t + minSpan, 1f)
                crop.copy(left = l, top = t, right = r, bottom = b)
              }
            onCropChange(updated)
          },
        )
      }
  ) {
    val w = size.width
    val h = size.height
    val l = crop.left * w
    val t = crop.top * h
    val r = crop.right * w
    val b = crop.bottom * h

    // Darken cropped-out margins
    drawRect(scrimColor, topLeft = Offset.Zero, size = Size(w, t))
    drawRect(scrimColor, topLeft = Offset(0f, b), size = Size(w, h - b))
    drawRect(scrimColor, topLeft = Offset(0f, t), size = Size(l, b - t))
    drawRect(scrimColor, topLeft = Offset(r, t), size = Size(w - r, b - t))

    // Rule of thirds grid
    val cw = r - l
    val ch = b - t
    val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
    for (i in 1..2) {
      drawLine(
        color = gridColor,
        start = Offset(l + cw * i / 3f, t),
        end = Offset(l + cw * i / 3f, b),
        strokeWidth = 1.5f,
        pathEffect = dash,
      )
      drawLine(
        color = gridColor,
        start = Offset(l, t + ch * i / 3f),
        end = Offset(r, t + ch * i / 3f),
        strokeWidth = 1.5f,
        pathEffect = dash,
      )
    }

    // Active crop border
    drawRect(
      color = accentColor,
      topLeft = Offset(l, t),
      size = Size(cw, ch),
      style = Stroke(width = 3.5f),
    )

    // Bold corner L-handles
    val len = 26f.coerceAtMost(minOf(cw, ch) * 0.25f)
    val stroke = 8f
    drawLine(accentColor, Offset(l, t), Offset(l + len, t), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(accentColor, Offset(l, t), Offset(l, t + len), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(accentColor, Offset(r, t), Offset(r - len, t), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(accentColor, Offset(r, t), Offset(r, t + len), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(accentColor, Offset(l, b), Offset(l + len, b), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(accentColor, Offset(l, b), Offset(l, b - len), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(accentColor, Offset(r, b), Offset(r - len, b), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(accentColor, Offset(r, b), Offset(r, b - len), strokeWidth = stroke, cap = StrokeCap.Round)
  }
}

@Composable
fun PillBadge(
  text: String,
  containerColor: Color,
  contentColor: Color,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    color = containerColor,
    shape = RoundedCornerShape(999.dp),
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      color = contentColor,
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
    )
  }
}
