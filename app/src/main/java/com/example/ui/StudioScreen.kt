package com.example.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.HistoryEntity
import com.example.model.MediaKind
import com.example.model.RemovalMode
import com.example.processing.MediaStoreHelper
import com.example.ui.components.PillBadge
import java.io.File
import kotlin.math.roundToInt

@Composable
fun StudioScreen(
  historyItems: List<HistoryEntity>,
  onPickImage: () -> Unit,
  onPickVideo: () -> Unit,
  onOpenCornerSampleImage: () -> Unit,
  onOpenCornerSampleVideo: () -> Unit,
  onOpenSampleImage: () -> Unit,
  onOpenSampleVideo: () -> Unit,
  onViewAllHistory: () -> Unit,
  onOpenHistoryItem: (HistoryEntity) -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
      modifier = Modifier.fillMaxSize().widthIn(max = 680.dp),
      contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
      // Brand Header
      item {
        Row(
          modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                text = "净影",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
              )
              PillBadge(
                text = "离线精修",
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
              )
            }
            Text(
              text = "图片与视频无痕去水印工作台",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = CircleShape,
            modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
              Icon(
                imageVector = Icons.Outlined.Shield,
                contentDescription = "本地隐私保护",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(15.dp),
              )
              Text(
                text = "本地处理",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
              )
            }
          }
        }
      }

      // Interactive Hero Split Showcase Card
      item {
        HeroShowcaseCard()
      }

      // Primary Creation Cards (Image + Video)
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          PrimaryStudioCard(
            title = "图片去水印",
            subtitle = "画笔涂抹 · 框选 · 裁剪",
            badge = "智能修补",
            icon = Icons.Outlined.Image,
            accentColor = MaterialTheme.colorScheme.primary,
            accentContainer = MaterialTheme.colorScheme.primaryContainer,
            testTag = "pick_image_card",
            onClick = onPickImage,
            modifier = Modifier.weight(1f),
          )
          PrimaryStudioCard(
            title = "视频去水印",
            subtitle = "逐帧修补 · 羽化 · 裁剪",
            badge = "保留音轨",
            icon = Icons.Outlined.Videocam,
            accentColor = MaterialTheme.colorScheme.secondary,
            accentContainer = MaterialTheme.colorScheme.secondaryContainer,
            testTag = "pick_video_card",
            onClick = onPickVideo,
            modifier = Modifier.weight(1f),
          )
        }
      }

      // Quick Demo Samples Section
      item {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = Icons.Outlined.AutoAwesome,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.tertiary,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "快速体验示例",
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onBackground,
            )
          }

          SampleAssetCard(
            drawableRes = R.drawable.img_sample_corner,
            title = "双角水印实测图（AI生成+即梦AI）",
            subtitle = "自动锁定左上与右下角，仅擦除文字笔画保留绸缎与云层纹理",
            tag = "双角实测",
            tagColor = MaterialTheme.colorScheme.primaryContainer,
            tagTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
            testTag = "corner_sample_image_button",
            onClick = onOpenCornerSampleImage,
          )

          SampleAssetCard(
            drawableRes = R.drawable.img_sample_corner,
            title = "双角水印实测视频（5 秒 MP4）",
            subtitle = "多帧静态水印识别，精准消除左上角与右下角固定标识",
            tag = "视频双角",
            tagColor = MaterialTheme.colorScheme.secondaryContainer,
            tagTextColor = MaterialTheme.colorScheme.onSecondaryContainer,
            isVideo = true,
            testTag = "corner_sample_video_button",
            onClick = onOpenCornerSampleVideo,
          )

          SampleAssetCard(
            drawableRes = R.drawable.img_sample_photo,
            title = "咖啡馆水印示例图",
            subtitle = "内置角落水印，点击体验一键涂抹消除",
            tag = "图片示例",
            tagColor = MaterialTheme.colorScheme.primaryContainer,
            tagTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
            testTag = "sample_image_button",
            onClick = onOpenSampleImage,
          )

          SampleAssetCard(
            drawableRes = R.drawable.img_video_poster,
            title = "山路延时水印视频",
            subtitle = "本地实时生成 4 秒 MP4 演示片段，直接体验视频去水印",
            tag = "视频示例",
            tagColor = MaterialTheme.colorScheme.secondaryContainer,
            tagTextColor = MaterialTheme.colorScheme.onSecondaryContainer,
            isVideo = true,
            testTag = "sample_video_button",
            onClick = onOpenSampleVideo,
          )
        }
      }

      // Recent Processed Strip
      if (historyItems.isNotEmpty()) {
        item {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "最近处理",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
              )
              Row(
                modifier =
                  Modifier.clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onViewAllHistory)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = "全部 (${historyItems.size})",
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.primary,
                )
                Icon(
                  imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                  contentDescription = "查看全部记录",
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(18.dp),
                )
              }
            }

            LazyRow(
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              modifier = Modifier.animateContentSize(),
            ) {
              items(historyItems.take(6), key = { it.id }) { item ->
                RecentHistoryThumb(item = item, onClick = { onOpenHistoryItem(item) })
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun HeroShowcaseCard() {
  var split by remember { mutableFloatStateOf(0.56f) }
  var widthPx by remember { mutableFloatStateOf(1f) }
  val previewPainter =
    if (LocalInspectionMode.current) painterResource(R.drawable.img_hero_studio) else null

  Surface(
    modifier =
      Modifier.fillMaxWidth()
        .aspectRatio(16f / 9f)
        .clip(RoundedCornerShape(22.dp))
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(22.dp))
        .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
        .pointerInput(Unit) {
          detectHorizontalDragGestures { change, dragAmount ->
            change.consume()
            split = (split + dragAmount / widthPx).coerceIn(0.14f, 0.86f)
          }
        },
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(22.dp),
  ) {
    Box(modifier = Modifier.fillMaxSize()) {
      // Base pristine image (after)
      AsyncImage(
        model = R.drawable.img_hero_studio,
        contentDescription = "净影效果展示图",
        placeholder = previewPainter,
        error = previewPainter,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )

      // Left clipped overlay simulating watermarked "before" side
      Box(
        modifier =
          Modifier.fillMaxSize().drawWithContent {
            clipRect(right = size.width * split) {
              this@drawWithContent.drawContent()
            }
          }
      ) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.2f)))
        // Crisp diagonal watermark marks on the "Before" side
        Column(
          modifier = Modifier.fillMaxSize().padding(20.dp),
          verticalArrangement = Arrangement.SpaceBetween,
        ) {
          Spacer(modifier = Modifier.height(8.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
          ) {
            repeat(3) {
              Text(
                text = "WATERMARK",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = Color.White.copy(alpha = 0.45f),
              )
            }
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
          ) {
            repeat(2) {
              Text(
                text = "@SAMPLE MARK",
                style = MaterialTheme.typography.labelLarge,
                color = Color.White.copy(alpha = 0.42f),
              )
            }
          }
          Spacer(modifier = Modifier.height(26.dp))
        }
      }

      // Vertical split divider handle
      Box(
        modifier =
          Modifier.fillMaxHeight()
            .width(2.dp)
            .offset { IntOffset((widthPx * split).roundToInt(), 0) }
            .background(Color.White.copy(alpha = 0.92f))
      )
      Surface(
        modifier =
          Modifier.align(Alignment.CenterStart)
            .offset { IntOffset((widthPx * split).roundToInt() - 18.dp.roundToPx(), 0) }
            .size(36.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary,
        shadowElevation = 6.dp,
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            imageVector = Icons.Outlined.CompareArrows,
            contentDescription = "拖动对比去水印效果",
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(18.dp),
          )
        }
      }

      // Bottom scrim + editorial headline
      Box(
        modifier =
          Modifier.fillMaxWidth()
            .align(Alignment.BottomCenter)
            .background(
              Brush.verticalGradient(
                listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
              )
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.Bottom,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "左右滑动预览 · 无痕还原",
              style = MaterialTheme.typography.titleMedium,
              color = Color.White,
            )
            Text(
              text = "多尺度纹理融合，自然过渡不留痕",
              style = MaterialTheme.typography.bodySmall,
              color = Color.White.copy(alpha = 0.8f),
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PillBadge(
              text = "去前",
              containerColor = Color.Black.copy(alpha = 0.55f),
              contentColor = Color.White,
            )
            PillBadge(
              text = "去后",
              containerColor = MaterialTheme.colorScheme.primary,
              contentColor = MaterialTheme.colorScheme.onPrimary,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun PrimaryStudioCard(
  title: String,
  subtitle: String,
  badge: String,
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  accentColor: Color,
  accentContainer: Color,
  testTag: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier =
      modifier
        .testTag(testTag)
        .clip(RoundedCornerShape(22.dp))
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(22.dp))
        .clickable(onClick = onClick),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shape = RoundedCornerShape(22.dp),
    tonalElevation = 2.dp,
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
      ) {
        Surface(
          color = accentContainer,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.size(48.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = icon,
              contentDescription = title,
              tint = accentColor,
              modifier = Modifier.size(26.dp),
            )
          }
        }
        PillBadge(
          text = badge,
          containerColor = accentContainer.copy(alpha = 0.7f),
          contentColor = accentColor,
        )
      }
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleLarge,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun SampleAssetCard(
  drawableRes: Int,
  title: String,
  subtitle: String,
  tag: String,
  tagColor: Color,
  tagTextColor: Color,
  testTag: String,
  isVideo: Boolean = false,
  onClick: () -> Unit,
) {
  val previewPainter = if (LocalInspectionMode.current) painterResource(drawableRes) else null
  Surface(
    modifier =
      Modifier.fillMaxWidth()
        .testTag(testTag)
        .clip(RoundedCornerShape(18.dp))
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
        .clickable(onClick = onClick),
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(18.dp),
  ) {
    Row(
      modifier = Modifier.padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Box(
        modifier = Modifier.size(width = 96.dp, height = 68.dp).clip(RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
      ) {
        AsyncImage(
          model = drawableRes,
          contentDescription = title,
          placeholder = previewPainter,
          error = previewPainter,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
        if (isVideo) {
          Box(
            modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Outlined.PlayCircleOutline,
              contentDescription = "播放视频示例",
              tint = Color.White,
              modifier = Modifier.size(28.dp),
            )
          }
        }
      }

      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PillBadge(text = tag, containerColor = tagColor, contentColor = tagTextColor)
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Icon(
        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
        contentDescription = "打开示例",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(22.dp),
      )
    }
  }
}

@Composable
private fun RecentHistoryThumb(
  item: HistoryEntity,
  onClick: () -> Unit,
) {
  val modeLabel = RemovalMode.entries.firstOrNull { it.name == item.removalMode }?.label ?: "已处理"
  val isVideo = item.mediaKind == MediaKind.VIDEO.name
  Surface(
    modifier =
      Modifier.width(132.dp)
        .clip(RoundedCornerShape(16.dp))
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
        .clickable(onClick = onClick),
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(16.dp),
  ) {
    Column {
      Box(
        modifier = Modifier.fillMaxWidth().height(88.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh),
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
          Surface(
            color = Color.Black.copy(alpha = 0.65f),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
          ) {
            Text(
              text = MediaStoreHelper.formatDuration(item.durationMs),
              style = MaterialTheme.typography.labelSmall,
              color = Color.White,
              modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
            )
          }
        }
      }
      Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = item.title,
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = modeLabel,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
    }
  }
}
