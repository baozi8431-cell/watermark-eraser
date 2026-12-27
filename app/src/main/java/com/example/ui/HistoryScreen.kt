package com.example.ui

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.data.HistoryEntity
import com.example.model.HistoryFilter
import com.example.model.MediaKind
import com.example.model.RemovalMode
import com.example.processing.MediaStoreHelper
import com.example.ui.components.PillBadge
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
  items: List<HistoryEntity>,
  filter: HistoryFilter,
  onSelectFilter: (HistoryFilter) -> Unit,
  onOpenPreview: (HistoryEntity) -> Unit,
  onSaveItem: (HistoryEntity) -> Unit,
  onDeleteItem: (HistoryEntity) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val filtered =
    remember(items, filter) {
      when (filter) {
        HistoryFilter.ALL -> items
        HistoryFilter.IMAGE -> items.filter { it.mediaKind == MediaKind.IMAGE.name }
        HistoryFilter.VIDEO -> items.filter { it.mediaKind == MediaKind.VIDEO.name }
      }
    }

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Column(modifier = Modifier.fillMaxSize().widthIn(max = 680.dp)) {
      Column(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "处理记录",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
          )
          Text(
            text = "共 ${filtered.size} 项",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          HistoryFilter.entries.forEach { f ->
            FilterChip(
              selected = f == filter,
              onClick = { onSelectFilter(f) },
              label = { Text(f.label, style = MaterialTheme.typography.labelLarge) },
              colors =
                FilterChipDefaults.filterChipColors(
                  selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                  selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
              modifier = Modifier.testTag("history_filter_${f.name.lowercase()}"),
            )
          }
        }
      }

      if (filtered.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxSize().padding(32.dp),
          contentAlignment = Alignment.Center,
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Surface(
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
              shape = RoundedCornerShape(24.dp),
              modifier = Modifier.size(72.dp),
            ) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  imageVector = Icons.Outlined.History,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(34.dp),
                )
              }
            }
            Text(
              text = "暂无处理记录",
              style = MaterialTheme.typography.titleLarge,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = "去工作台选择图片或视频开始清理水印，处理结果会自动保存在这里。",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
            )
          }
        }
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          items(filtered, key = { it.id }) { item ->
            HistoryRowCard(
              item = item,
              onClick = { onOpenPreview(item) },
              onSave = { onSaveItem(item) },
              onShare = {
                val f = File(item.outputPath)
                if (f.exists()) MediaStoreHelper.shareMediaFile(context, f, item.mimeType)
              },
              onDelete = { onDeleteItem(item) },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun HistoryRowCard(
  item: HistoryEntity,
  onClick: () -> Unit,
  onSave: () -> Unit,
  onShare: () -> Unit,
  onDelete: () -> Unit,
) {
  val isVideo = item.mediaKind == MediaKind.VIDEO.name
  val modeLabel = RemovalMode.entries.firstOrNull { it.name == item.removalMode }?.label ?: "已修补"
  val dateStr =
    remember(item.createdAt) {
      SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()).format(Date(item.createdAt))
    }

  Surface(
    modifier =
      Modifier.fillMaxWidth()
        .testTag("history_item_${item.id}")
        .clip(RoundedCornerShape(18.dp))
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
        .clickable(onClick = onClick),
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(18.dp),
  ) {
    Column {
      Row(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Box(
          modifier =
            Modifier.size(width = 88.dp, height = 72.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(MaterialTheme.colorScheme.surfaceContainerHigh),
          contentAlignment = Alignment.Center,
        ) {
          val thumbFile = File(item.thumbnailPath)
          if (thumbFile.exists()) {
            AsyncImage(
              model = thumbFile,
              contentDescription = item.title,
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize(),
            )
          } else {
            Icon(
              imageVector = if (isVideo) Icons.Outlined.VideoLibrary else Icons.Outlined.Image,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(28.dp),
            )
          }
          if (isVideo) {
            Box(
              modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = Icons.Outlined.PlayCircleOutline,
                contentDescription = "播放",
                tint = Color.White,
                modifier = Modifier.size(26.dp),
              )
            }
          }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            PillBadge(
              text = if (isVideo) "视频" else "图片",
              containerColor =
                if (isVideo) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.primaryContainer,
              contentColor =
                if (isVideo) MaterialTheme.colorScheme.onSecondaryContainer
                else MaterialTheme.colorScheme.onPrimaryContainer,
            )
            PillBadge(
              text = modeLabel,
              containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
              contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Text(
            text = item.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text =
              buildString {
                append("${item.width}×${item.height}")
                if (isVideo && item.durationMs > 0L) {
                  append(" · ${MediaStoreHelper.formatDuration(item.durationMs)}")
                }
                append(" · ${MediaStoreHelper.formatBytes(item.fileSizeBytes)}")
                append(" · $dateStr")
              },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      Row(
        modifier =
          Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(onClick = onSave, modifier = Modifier.testTag("history_save_${item.id}")) {
          Icon(
            imageVector = Icons.Outlined.SaveAlt,
            contentDescription = "保存到相册",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
          )
        }
        IconButton(onClick = onShare, modifier = Modifier.testTag("history_share_${item.id}")) {
          Icon(
            imageVector = Icons.Outlined.Share,
            contentDescription = "分享",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
          )
        }
        IconButton(onClick = onDelete, modifier = Modifier.testTag("history_delete_${item.id}")) {
          Icon(
            imageVector = Icons.Outlined.DeleteOutline,
            contentDescription = "删除记录",
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(20.dp),
          )
        }
      }
    }
  }
}

@Composable
fun HistoryPreviewDialog(
  item: HistoryEntity,
  onDismiss: () -> Unit,
  onSave: () -> Unit,
  onDelete: () -> Unit,
) {
  val context = LocalContext.current
  val isVideo = item.mediaKind == MediaKind.VIDEO.name
  val file = remember(item.outputPath) { File(item.outputPath) }

  BackHandler(onBack = onDismiss)

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      modifier = Modifier.fillMaxSize().padding(16.dp),
      shape = RoundedCornerShape(24.dp),
      color = MaterialTheme.colorScheme.surface,
    ) {
      Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = item.title,
              style = MaterialTheme.typography.titleLarge,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = "${item.width}×${item.height} · ${MediaStoreHelper.formatBytes(item.fileSizeBytes)}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          IconButton(onClick = onDismiss) {
            Icon(
              imageVector = Icons.Outlined.Close,
              contentDescription = "关闭预览",
              tint = MaterialTheme.colorScheme.onSurface,
            )
          }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Box(
          modifier =
            Modifier.weight(1f)
              .fillMaxWidth()
              .clip(RoundedCornerShape(18.dp))
              .background(Color.Black),
          contentAlignment = Alignment.Center,
        ) {
          if (!file.exists()) {
            Text(
              text = "文件已被移除",
              style = MaterialTheme.typography.bodyLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          } else if (isVideo) {
            AndroidView(
              factory = { ctx ->
                VideoView(ctx).apply {
                  val controller = MediaController(ctx)
                  controller.setAnchorView(this)
                  setMediaController(controller)
                  setVideoURI(Uri.fromFile(file))
                  setOnPreparedListener { mp ->
                    mp.isLooping = true
                    start()
                  }
                }
              },
              modifier = Modifier.fillMaxWidth().aspectRatio(
                (item.width.toFloat() / item.height.coerceAtLeast(1)).coerceIn(0.56f, 1.9f)
              ),
            )
          } else {
            AsyncImage(
              model = file,
              contentDescription = item.title,
              contentScale = ContentScale.Fit,
              modifier = Modifier.fillMaxSize(),
            )
          }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          OutlinedButton(
            onClick = {
              onDelete()
              onDismiss()
            },
            modifier = Modifier.height(48.dp),
          ) {
            Icon(
              imageVector = Icons.Outlined.DeleteOutline,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.error,
              modifier = Modifier.size(18.dp),
            )
          }
          OutlinedButton(
            onClick = {
              if (file.exists()) MediaStoreHelper.shareMediaFile(context, file, item.mimeType)
            },
            modifier = Modifier.weight(1f).height(48.dp),
          ) {
            Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.size(6.dp))
            Text("分享")
          }
          Button(
            onClick = onSave,
            modifier = Modifier.weight(1.2f).height(48.dp),
          ) {
            Icon(Icons.Outlined.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.size(6.dp))
            Text("保存相册")
          }
        }
      }
    }
  }
}
