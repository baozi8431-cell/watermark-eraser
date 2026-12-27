package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.HistoryEntity
import com.example.model.AppScreen
import com.example.model.BottomTab
import com.example.ui.HistoryPreviewDialog
import com.example.ui.HistoryScreen
import com.example.ui.ImageEditorScreen
import com.example.ui.SettingsScreen
import com.example.ui.StudioScreen
import com.example.ui.StudioViewModel
import com.example.ui.VideoEditorScreen
import com.example.ui.theme.ClearFrameTheme

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(Color.Transparent.toArgb()),
      navigationBarStyle = SystemBarStyle.dark(Color.Transparent.toArgb()),
    )
    setContent {
      ClearFrameTheme {
        ClearFrameRoot()
      }
    }
  }
}

@Composable
fun ClearFrameRoot(vm: StudioViewModel = viewModel()) {
  val currentScreen by vm.currentScreen.collectAsStateWithLifecycle()
  val currentTab by vm.currentTab.collectAsStateWithLifecycle()
  val historyFilter by vm.historyFilter.collectAsStateWithLifecycle()
  val historyItems by vm.historyItems.collectAsStateWithLifecycle()
  val settings by vm.settings.collectAsStateWithLifecycle()
  val storageBytes by vm.storageBytes.collectAsStateWithLifecycle()
  val imageState by vm.imageState.collectAsStateWithLifecycle()
  val videoState by vm.videoState.collectAsStateWithLifecycle()
  val snackbarMessage by vm.snackbarMessage.collectAsStateWithLifecycle()

  val snackbarHostState = remember { SnackbarHostState() }
  var previewHistoryItem by remember { mutableStateOf<HistoryEntity?>(null) }

  // Zero-permission Android Photo Picker launchers
  val imagePicker =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.PickVisualMedia(),
      onResult = { uri -> uri?.let { vm.openImageFromUri(it) } },
    )

  val videoPicker =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.PickVisualMedia(),
      onResult = { uri -> uri?.let { vm.openVideoFromUri(it) } },
    )

  LaunchedEffect(snackbarMessage) {
    val msg = snackbarMessage ?: return@LaunchedEffect
    snackbarHostState.showSnackbar(msg)
    vm.clearSnackbar()
  }

  Box(modifier = Modifier.fillMaxSize()) {
    AnimatedContent(
      targetState = currentScreen,
      transitionSpec = { fadeIn() togetherWith fadeOut() },
      label = "screen_transition",
    ) { screen ->
      when (screen) {
        AppScreen.ImageEditor -> {
          ImageEditorScreen(
            state = imageState,
            onBack = vm::navigateHome,
            onSelectTool = vm::setImageTool,
            onSelectMode = vm::setImageRemovalMode,
            onUnblendStrengthChange = vm::setImageUnblendStrength,
            onWatermarkToneChange = vm::setImageWatermarkTone,
            onBrushSizeChange = vm::setBrushSize,
            onAddStroke = vm::addBrushStroke,
            onAddRegion = vm::addImageRegion,
            onRemoveRegion = vm::removeImageRegion,
            onApplyCornerPreset = vm::applyImageCornerPreset,
            onCropChange = vm::updateImageCrop,
            onUndo = vm::undoImageStroke,
            onRedo = vm::redoImageStroke,
            onClearMask = vm::clearImageMask,
            onComparePositionChange = vm::setImageComparePosition,
            onProcess = vm::processCurrentImage,
            onCancelProcessing = vm::cancelProcessing,
            onBackToMask = vm::backToMaskEditor,
            onContinueEditing = vm::continueEditingResult,
            onSaveToGallery = vm::saveImageToGallery,
          )
        }

        AppScreen.VideoEditor -> {
          VideoEditorScreen(
            state = videoState,
            onBack = vm::navigateHome,
            onSeekPreview = vm::seekVideoPreview,
            onSelectMode = vm::setVideoRemovalMode,
            onUnblendStrengthChange = vm::setVideoUnblendStrength,
            onWatermarkToneChange = vm::setVideoWatermarkTone,
            onTimeRangeChange = vm::updateVideoTimeRange,
            onAddRegion = vm::addVideoRegion,
            onSelectRegion = vm::selectVideoRegion,
            onUpdateRegion = vm::updateVideoRegion,
            onRemoveRegion = vm::removeVideoRegion,
            onApplyCornerPreset = vm::applyVideoCornerPreset,
            onCropChange = vm::updateVideoCrop,
            onProcess = vm::processCurrentVideo,
            onCancelProcessing = vm::cancelProcessing,
            onBackToEditor = vm::backToVideoEditor,
            onSaveToGallery = vm::saveVideoToGallery,
          )
        }

        AppScreen.Home -> {
          BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavRail = maxWidth >= 600.dp

            Scaffold(
              containerColor = MaterialTheme.colorScheme.background,
              contentWindowInsets = WindowInsets.safeDrawing,
              snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
              bottomBar = {
                if (!useNavRail) {
                  NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    BottomTab.entries.forEach { tab ->
                      val selected = tab == currentTab
                      NavigationBarItem(
                        selected = selected,
                        onClick = { vm.selectTab(tab) },
                        icon = {
                          Icon(
                            imageVector = tab.iconForState(selected),
                            contentDescription = tab.label,
                          )
                        },
                        label = { Text(tab.label) },
                        modifier = Modifier.testTag("nav_${tab.name.lowercase()}"),
                      )
                    }
                  }
                }
              },
            ) { innerPadding ->
              Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                if (useNavRail) {
                  NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                    BottomTab.entries.forEach { tab ->
                      val selected = tab == currentTab
                      NavigationRailItem(
                        selected = selected,
                        onClick = { vm.selectTab(tab) },
                        icon = {
                          Icon(
                            imageVector = tab.iconForState(selected),
                            contentDescription = tab.label,
                          )
                        },
                        label = { Text(tab.label) },
                        modifier = Modifier.testTag("rail_${tab.name.lowercase()}"),
                      )
                    }
                  }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                  when (currentTab) {
                    BottomTab.STUDIO ->
                      StudioScreen(
                        historyItems = historyItems,
                        onPickImage = {
                          imagePicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                          )
                        },
                        onPickVideo = {
                          videoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                          )
                        },
                        onOpenCornerSampleImage = vm::openCornerSampleImage,
                        onOpenCornerSampleVideo = vm::openCornerSampleVideo,
                        onOpenSampleImage = vm::openSampleImage,
                        onOpenSampleVideo = vm::openSampleVideo,
                        onViewAllHistory = { vm.selectTab(BottomTab.HISTORY) },
                        onOpenHistoryItem = { previewHistoryItem = it },
                      )

                    BottomTab.HISTORY ->
                      HistoryScreen(
                        items = historyItems,
                        filter = historyFilter,
                        onSelectFilter = vm::setHistoryFilter,
                        onOpenPreview = { previewHistoryItem = it },
                        onSaveItem = vm::saveHistoryItemToGallery,
                        onDeleteItem = vm::deleteHistoryItem,
                      )

                    BottomTab.SETTINGS ->
                      SettingsScreen(
                        settings = settings,
                        storageBytes = storageBytes,
                        historyCount = historyItems.size,
                        onSetExportFormat = vm::setExportFormat,
                        onSetJpegQuality = vm::setJpegQuality,
                        onSetDefaultVideoMode = vm::setDefaultVideoMode,
                        onSetVideoMaxHeight = vm::setVideoMaxHeight,
                        onClearTempCache = vm::clearTempCache,
                        onClearAllHistory = vm::clearAllHistory,
                      )
                  }
                }
              }
            }
          }
        }
      }
    }

    // Snackbar overlay also visible inside full-screen editors
    if (currentScreen != AppScreen.Home) {
      SnackbarHost(
        hostState = snackbarHostState,
        modifier =
          Modifier.align(androidx.compose.ui.Alignment.BottomCenter)
            .padding(bottom = 24.dp),
      )
    }

    previewHistoryItem?.let { item ->
      HistoryPreviewDialog(
        item = item,
        onDismiss = { previewHistoryItem = null },
        onSave = { vm.saveHistoryItemToGallery(item) },
        onDelete = { vm.deleteHistoryItem(item) },
      )
    }
  }
}

private fun BottomTab.iconForState(selected: Boolean) =
  when (this) {
    BottomTab.STUDIO -> if (selected) Icons.Filled.AutoFixHigh else Icons.Outlined.AutoFixHigh
    BottomTab.HISTORY -> if (selected) Icons.Filled.History else Icons.Outlined.History
    BottomTab.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
  }
