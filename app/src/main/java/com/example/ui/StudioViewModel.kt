package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ClearFrameApp
import com.example.data.HistoryEntity
import com.example.data.UserSettings
import com.example.model.AppScreen
import com.example.model.BottomTab
import com.example.model.BrushStroke
import com.example.model.CornerPreset
import com.example.model.ExportFormat
import com.example.model.HistoryFilter
import com.example.model.ImageTool
import com.example.model.MediaKind
import com.example.model.NormalizedRegion
import com.example.model.ProcessingStatus
import com.example.model.RemovalMode
import com.example.model.VideoMetadata
import com.example.model.WatermarkTone
import com.example.processing.AlphaUnblender
import com.example.processing.CornerWatermarkDetector
import com.example.processing.DemoMediaGenerator
import com.example.processing.ImageInpainter
import com.example.processing.MediaStoreHelper
import com.example.processing.VideoWatermarkProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Immutable
data class ImageEditorState(
  val title: String = "图片编辑",
  val originalBitmap: Bitmap? = null,
  val resultBitmap: Bitmap? = null,
  val savedOutputFile: File? = null,
  val activeTool: ImageTool = ImageTool.BOX,
  val removalMode: RemovalMode = RemovalMode.TRUE_UNBLEND,
  val unblendStrength: Float = 1.0f,
  val watermarkTone: WatermarkTone = WatermarkTone.AUTO,
  val brushSizeNormalized: Float = 0.042f,
  val strokes: List<BrushStroke> = emptyList(),
  val redoStrokes: List<BrushStroke> = emptyList(),
  val regions: List<NormalizedRegion> = emptyList(),
  val cropRegion: NormalizedRegion = NormalizedRegion.FULL,
  val comparePosition: Float = 0.5f,
  val isShowingResult: Boolean = false,
  val isSavedToGallery: Boolean = false,
  val processing: ProcessingStatus = ProcessingStatus(),
) {
  val hasMask: Boolean
    get() = strokes.isNotEmpty() || regions.isNotEmpty() || isCropped

  val isCropped: Boolean
    get() =
      cropRegion.left > 0.008f ||
        cropRegion.top > 0.008f ||
        cropRegion.right < 0.992f ||
        cropRegion.bottom < 0.992f
}

@Immutable
data class VideoEditorState(
  val title: String = "视频编辑",
  val sourceUri: Uri? = null,
  val metadata: VideoMetadata? = null,
  val filmstrip: List<Bitmap> = emptyList(),
  val previewFrame: Bitmap? = null,
  val currentPositionMs: Long = 0L,
  val rangeStartMs: Long = 0L,
  val rangeEndMs: Long = 0L,
  val regions: List<NormalizedRegion> = emptyList(),
  val selectedRegionId: String? = null,
  val cropRegion: NormalizedRegion = NormalizedRegion.FULL,
  val removalMode: RemovalMode = RemovalMode.TRUE_UNBLEND,
  val unblendStrength: Float = 1.0f,
  val watermarkTone: WatermarkTone = WatermarkTone.AUTO,
  val outputFile: File? = null,
  val isShowingResult: Boolean = false,
  val isSavedToGallery: Boolean = false,
  val isSampleVideo: Boolean = false,
  val processing: ProcessingStatus = ProcessingStatus(),
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {
  private val app = application as ClearFrameApp
  private val historyRepo = app.historyRepository
  private val prefsRepo = app.preferencesRepository

  val historyItems: StateFlow<List<HistoryEntity>> =
    historyRepo.allItems.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = emptyList(),
    )

  val settings: StateFlow<UserSettings> =
    prefsRepo.settings.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = UserSettings(),
    )

  private val _currentScreen = MutableStateFlow<AppScreen>(AppScreen.Home)
  val currentScreen: StateFlow<AppScreen> = _currentScreen.asStateFlow()

  private val _currentTab = MutableStateFlow(BottomTab.STUDIO)
  val currentTab: StateFlow<BottomTab> = _currentTab.asStateFlow()

  private val _historyFilter = MutableStateFlow(HistoryFilter.ALL)
  val historyFilter: StateFlow<HistoryFilter> = _historyFilter.asStateFlow()

  private val _imageState = MutableStateFlow(ImageEditorState())
  val imageState: StateFlow<ImageEditorState> = _imageState.asStateFlow()

  private val _videoState = MutableStateFlow(VideoEditorState())
  val videoState: StateFlow<VideoEditorState> = _videoState.asStateFlow()

  private val _storageBytes = MutableStateFlow(0L)
  val storageBytes: StateFlow<Long> = _storageBytes.asStateFlow()

  private val _snackbarMessage = MutableStateFlow<String?>(null)
  val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

  private val _isPreparingSample = MutableStateFlow(false)
  val isPreparingSample: StateFlow<Boolean> = _isPreparingSample.asStateFlow()

  private var activeProcessingJob: Job? = null
  private var activeFrameJob: Job? = null

  init {
    refreshStorageSize()
  }

  fun selectTab(tab: BottomTab) {
    _currentTab.value = tab
    if (tab == BottomTab.SETTINGS) refreshStorageSize()
  }

  fun setHistoryFilter(filter: HistoryFilter) {
    _historyFilter.value = filter
  }

  fun clearSnackbar() {
    _snackbarMessage.value = null
  }

  fun emitMessage(msg: String) {
    _snackbarMessage.value = msg
  }

  fun navigateHome() {
    activeProcessingJob?.cancel()
    _currentScreen.value = AppScreen.Home
    refreshStorageSize()
  }

  // ---- Image Editor Actions ----

  fun openImageFromUri(uri: Uri) {
    viewModelScope.launch {
      _imageState.value =
        ImageEditorState(
          title = "图片去水印",
          processing = ProcessingStatus(isProcessing = true, progress = 0.2f, label = "正在读取图片..."),
        )
      _currentScreen.value = AppScreen.ImageEditor
      val bitmap = MediaStoreHelper.decodeSampledBitmap(app, uri, maxDimension = 1440)
      if (bitmap == null) {
        _snackbarMessage.value = "无法读取所选图片，请重新选择"
        _currentScreen.value = AppScreen.Home
        return@launch
      }
      _imageState.value =
        ImageEditorState(
          title = "图片去水印",
          originalBitmap = bitmap,
          activeTool = ImageTool.BOX,
          removalMode = RemovalMode.TRUE_UNBLEND,
        )
    }
  }

  fun openCornerSampleImage() {
    viewModelScope.launch {
      _imageState.value =
        ImageEditorState(
          title = "双角水印实测图",
          processing = ProcessingStatus(isProcessing = true, progress = 0.25f, label = "正在识别左上与右下角水印..."),
        )
      _currentScreen.value = AppScreen.ImageEditor
      val sample = DemoMediaGenerator.getCornerSampleImage(app)
      val detected =
        withContext(Dispatchers.Default) {
          CornerWatermarkDetector.detectCorners(sample, listOf(CornerPreset.BOTH_DIAG))
        }
      _imageState.value =
        ImageEditorState(
          title = "双角水印实测图",
          originalBitmap = sample,
          activeTool = ImageTool.BOX,
          removalMode = RemovalMode.TRUE_UNBLEND,
          unblendStrength = 1.0f,
          watermarkTone = WatermarkTone.AUTO,
          regions = detected,
        )
      _snackbarMessage.value = "已锁定左上与右下角水印，点击即可无痕还原底图"
    }
  }

  fun applyImageCornerPreset(preset: CornerPreset) {
    val bmp = _imageState.value.originalBitmap ?: return
    viewModelScope.launch {
      val detected =
        withContext(Dispatchers.Default) {
          CornerWatermarkDetector.detectCorners(bmp, listOf(preset))
        }
      _imageState.update { state ->
        val nextRegions =
          if (preset == CornerPreset.BOTH_DIAG) {
            val other = state.regions.filterNot { it.id == "corner_tl" || it.id == "corner_br" }
            other + detected
          } else {
            val targetId = detected.firstOrNull()?.id
            val existing = state.regions.any { it.id == targetId }
            if (existing) state.regions.filterNot { it.id == targetId }
            else state.regions + detected
          }
        state.copy(
          regions = nextRegions,
          activeTool = ImageTool.BOX,
          removalMode = if (state.removalMode == RemovalMode.CROP) RemovalMode.TRUE_UNBLEND else state.removalMode,
          isShowingResult = false,
          isSavedToGallery = false,
        )
      }
      _snackbarMessage.value =
        if (preset == CornerPreset.BOTH_DIAG) "已智能识别左上+右下角水印"
        else "已切换${preset.label}水印框"
    }
  }

  fun setImageUnblendStrength(strength: Float) {
    _imageState.update { it.copy(unblendStrength = strength.coerceIn(0.45f, 1.45f)) }
  }

  fun setImageWatermarkTone(tone: WatermarkTone) {
    _imageState.update { it.copy(watermarkTone = tone) }
  }

  fun setVideoUnblendStrength(strength: Float) {
    _videoState.update { it.copy(unblendStrength = strength.coerceIn(0.45f, 1.45f)) }
  }

  fun setVideoWatermarkTone(tone: WatermarkTone) {
    _videoState.update { it.copy(watermarkTone = tone) }
  }

  fun openSampleImage() {
    viewModelScope.launch {
      _imageState.value =
        ImageEditorState(
          title = "咖啡馆水印示例图",
          processing = ProcessingStatus(isProcessing = true, progress = 0.3f, label = "正在准备示例图..."),
        )
      _currentScreen.value = AppScreen.ImageEditor
      val sample = DemoMediaGenerator.getOrCreateSampleImage(app)
      val preRegion =
        NormalizedRegion(
          id = "sample_wm_box",
          left = 0.635f,
          top = 0.855f,
          right = 0.96f,
          bottom = 0.955f,
        )
      _imageState.value =
        ImageEditorState(
          title = "咖啡馆水印示例图",
          originalBitmap = sample,
          activeTool = ImageTool.BOX,
          removalMode = RemovalMode.TRUE_UNBLEND,
          regions = listOf(preRegion),
        )
    }
  }

  fun setImageTool(tool: ImageTool) {
    _imageState.update { it.copy(activeTool = tool, isShowingResult = false) }
  }

  fun setImageRemovalMode(mode: RemovalMode) {
    _imageState.update {
      it.copy(
        removalMode = mode,
        activeTool = if (mode == RemovalMode.CROP) ImageTool.CROP else if (it.activeTool == ImageTool.CROP) ImageTool.BRUSH else it.activeTool,
        isShowingResult = false,
      )
    }
  }

  fun setBrushSize(normalizedRadius: Float) {
    _imageState.update { it.copy(brushSizeNormalized = normalizedRadius.coerceIn(0.015f, 0.095f)) }
  }

  fun addBrushStroke(stroke: BrushStroke) {
    if (stroke.points.isEmpty()) return
    _imageState.update {
      it.copy(
        strokes = it.strokes + stroke,
        redoStrokes = emptyList(),
        isShowingResult = false,
        isSavedToGallery = false,
      )
    }
  }

  fun addImageRegion(region: NormalizedRegion) {
    val norm = region.normalized()
    if (!norm.isValid()) return
    _imageState.update {
      it.copy(
        regions = it.regions + norm,
        isShowingResult = false,
        isSavedToGallery = false,
      )
    }
  }

  fun removeImageRegion(id: String) {
    _imageState.update {
      it.copy(
        regions = it.regions.filterNot { r -> r.id == id },
        isShowingResult = false,
      )
    }
  }

  fun updateImageCrop(crop: NormalizedRegion) {
    val n = crop.normalized()
    if (n.width >= 0.2f && n.height >= 0.2f) {
      _imageState.update { it.copy(cropRegion = n, isShowingResult = false, isSavedToGallery = false) }
    }
  }

  fun undoImageStroke() {
    _imageState.update { state ->
      if (state.strokes.isNotEmpty()) {
        state.copy(
          strokes = state.strokes.dropLast(1),
          redoStrokes = state.redoStrokes + state.strokes.last(),
          isShowingResult = false,
        )
      } else if (state.regions.isNotEmpty()) {
        state.copy(regions = state.regions.dropLast(1), isShowingResult = false)
      } else {
        state
      }
    }
  }

  fun redoImageStroke() {
    _imageState.update { state ->
      if (state.redoStrokes.isEmpty()) return@update state
      val restored = state.redoStrokes.last()
      state.copy(
        strokes = state.strokes + restored,
        redoStrokes = state.redoStrokes.dropLast(1),
        isShowingResult = false,
      )
    }
  }

  fun clearImageMask() {
    _imageState.update {
      it.copy(
        strokes = emptyList(),
        redoStrokes = emptyList(),
        regions = emptyList(),
        cropRegion = NormalizedRegion.FULL,
        isShowingResult = false,
      )
    }
  }

  fun setImageComparePosition(pos: Float) {
    _imageState.update { it.copy(comparePosition = pos.coerceIn(0.05f, 0.95f)) }
  }

  fun continueEditingResult() {
    _imageState.update { state ->
      val nextBase = state.resultBitmap ?: return@update state
      state.copy(
        originalBitmap = nextBase,
        resultBitmap = null,
        savedOutputFile = null,
        strokes = emptyList(),
        redoStrokes = emptyList(),
        regions = emptyList(),
        cropRegion = NormalizedRegion.FULL,
        isShowingResult = false,
        isSavedToGallery = false,
      )
    }
  }

  fun backToMaskEditor() {
    _imageState.update { it.copy(isShowingResult = false) }
  }

  fun processCurrentImage() {
    val state = _imageState.value
    val src = state.originalBitmap ?: return
    if (state.processing.isProcessing) return
    if (!state.hasMask && state.removalMode != RemovalMode.CROP) {
      _snackbarMessage.value = "请先用画笔涂抹或框选水印区域"
      return
    }

    activeProcessingJob?.cancel()
    activeProcessingJob =
      viewModelScope.launch {
        _imageState.update {
          it.copy(
            processing = ProcessingStatus(isProcessing = true, progress = 0.05f, label = "正在分析水印边缘..."),
          )
        }
        try {
          val result =
            withContext(Dispatchers.Default) {
              ImageInpainter.processImage(
                source = src,
                strokes = state.strokes,
                regions = state.regions,
                crop = state.cropRegion,
                mode = state.removalMode,
                unblendParams =
                  AlphaUnblender.UnblendParams(
                    strength = state.unblendStrength,
                    tone = state.watermarkTone,
                  ),
              ) { p ->
                val text =
                  when {
                    state.removalMode == RemovalMode.TRUE_UNBLEND -> "正在反推透明度并还原原始底图..."
                    p < 0.3f -> "正在构建多尺度纹理..."
                    p < 0.8f -> "正在智能融合修补区域..."
                    else -> "正在羽化边缘细节..."
                  }
                _imageState.update {
                  it.copy(processing = ProcessingStatus(isProcessing = true, progress = p, label = text))
                }
              }
            }

          val currentSettings = settings.value
          val outputFile =
            MediaStoreHelper.saveBitmapToAppStorage(
              context = app,
              bitmap = result,
              format = currentSettings.exportFormat,
              quality = currentSettings.jpegQuality,
              prefix = "clear_img",
            )

          historyRepo.insert(
            HistoryEntity(
              title = state.title,
              mediaKind = MediaKind.IMAGE.name,
              removalMode = state.removalMode.name,
              outputPath = outputFile.absolutePath,
              thumbnailPath = outputFile.absolutePath,
              width = result.width,
              height = result.height,
              fileSizeBytes = outputFile.length(),
              mimeType = currentSettings.exportFormat.mimeType,
              extension = currentSettings.exportFormat.extension,
            )
          )

          _imageState.update {
            it.copy(
              resultBitmap = result,
              savedOutputFile = outputFile,
              comparePosition = 0.5f,
              isShowingResult = true,
              isSavedToGallery = false,
              processing = ProcessingStatus(isProcessing = false, progress = 1f),
            )
          }
          _snackbarMessage.value = "去水印完成，可左右拖动对比效果"
          refreshStorageSize()
        } catch (_: kotlinx.coroutines.CancellationException) {
          _imageState.update { it.copy(processing = ProcessingStatus()) }
        } catch (_: Exception) {
          _imageState.update { it.copy(processing = ProcessingStatus()) }
          _snackbarMessage.value = "处理失败，请缩小选区后重试"
        }
      }
  }

  fun saveImageToGallery() {
    val file = _imageState.value.savedOutputFile ?: return
    val fmt = settings.value.exportFormat
    viewModelScope.launch {
      val result =
        MediaStoreHelper.exportImageToGallery(
          context = app,
          sourceFile = file,
          mimeType = if (file.extension.equals("png", true)) "image/png" else fmt.mimeType,
          extension = file.extension.ifBlank { fmt.extension },
        )
      if (result.isSuccess) {
        _imageState.update { it.copy(isSavedToGallery = true) }
        _snackbarMessage.value = "已保存无水印图片到相册"
      } else {
        _snackbarMessage.value = "保存到相册失败，请重试"
      }
    }
  }

  // ---- Video Editor Actions ----

  fun openVideoFromUri(uri: Uri, title: String = "视频去水印", isSample: Boolean = false) {
    viewModelScope.launch {
      val defaultMode = settings.value.defaultVideoMode
      _videoState.value =
        VideoEditorState(
          title = title,
          sourceUri = uri,
          removalMode = defaultMode,
          isSampleVideo = isSample,
          processing = ProcessingStatus(isProcessing = true, progress = 0.15f, label = "正在解析视频帧..."),
        )
      _currentScreen.value = AppScreen.VideoEditor

      val meta = VideoWatermarkProcessor.readMetadata(app, uri)
      if (meta == null) {
        _snackbarMessage.value = "无法解析该视频，请选择 MP4/MOV 视频"
        _currentScreen.value = AppScreen.Home
        return@launch
      }

      val firstFrame = VideoWatermarkProcessor.extractFrame(app, uri, 0L, maxSide = 960)
      val strip = VideoWatermarkProcessor.extractFilmstrip(app, uri, meta.durationMs, count = 7)

      val initialRegions =
        withContext(Dispatchers.Default) {
          if (firstFrame != null) {
            CornerWatermarkDetector.detectCorners(firstFrame, listOf(CornerPreset.BOTH_DIAG))
          } else {
            listOf(
              CornerWatermarkDetector.defaultRegionFor(CornerPreset.TOP_LEFT),
              CornerWatermarkDetector.defaultRegionFor(CornerPreset.BOTTOM_RIGHT),
            )
          }
        }

      _videoState.value =
        VideoEditorState(
          title = title,
          sourceUri = uri,
          metadata = meta,
          filmstrip = strip,
          previewFrame = firstFrame,
          currentPositionMs = 0L,
          rangeStartMs = 0L,
          rangeEndMs = meta.durationMs,
          regions = initialRegions,
          selectedRegionId = initialRegions.firstOrNull()?.id,
          removalMode = defaultMode,
          isSampleVideo = isSample,
        )
      _snackbarMessage.value = "已自动锁定左上与右下角水印，可直接微调或导出"
    }
  }

  fun openCornerSampleVideo() {
    if (_isPreparingSample.value) return
    viewModelScope.launch {
      _isPreparingSample.value = true
      _videoState.value =
        VideoEditorState(
          title = "双角水印实测视频",
          isSampleVideo = true,
          processing = ProcessingStatus(isProcessing = true, progress = 0.25f, label = "正在加载实测视频..."),
        )
      _currentScreen.value = AppScreen.VideoEditor
      val res = DemoMediaGenerator.getOrCopyCornerSampleVideo(app)
      _isPreparingSample.value = false
      val file = res.getOrNull()
      if (file == null) {
        _snackbarMessage.value = "加载示例视频失败"
        _currentScreen.value = AppScreen.Home
        return@launch
      }
      openVideoFromUri(Uri.fromFile(file), title = "双角水印实测视频", isSample = true)
    }
  }

  fun applyVideoCornerPreset(preset: CornerPreset) {
    val frame = _videoState.value.previewFrame
    viewModelScope.launch {
      val detected =
        if (frame != null) {
          withContext(Dispatchers.Default) {
            CornerWatermarkDetector.detectCorners(frame, listOf(preset))
          }
        } else {
          if (preset == CornerPreset.BOTH_DIAG) {
            listOf(
              CornerWatermarkDetector.defaultRegionFor(CornerPreset.TOP_LEFT),
              CornerWatermarkDetector.defaultRegionFor(CornerPreset.BOTTOM_RIGHT),
            )
          } else {
            listOf(CornerWatermarkDetector.defaultRegionFor(preset))
          }
        }

      _videoState.update { state ->
        val nextRegions =
          if (preset == CornerPreset.BOTH_DIAG) {
            val other = state.regions.filterNot { it.id == "corner_tl" || it.id == "corner_br" }
            other + detected
          } else {
            val targetId = detected.firstOrNull()?.id
            val existing = state.regions.any { it.id == targetId }
            if (existing) state.regions.filterNot { it.id == targetId }
            else state.regions + detected
          }
        state.copy(
          regions = nextRegions,
          selectedRegionId = nextRegions.lastOrNull()?.id,
          removalMode = if (state.removalMode == RemovalMode.CROP) RemovalMode.SMART_LOGO else state.removalMode,
          isShowingResult = false,
        )
      }
      _snackbarMessage.value =
        if (preset == CornerPreset.BOTH_DIAG) "已智能识别左上+右下角水印"
        else "已切换${preset.label}水印框"
    }
  }

  fun openSampleVideo() {
    if (_isPreparingSample.value) return
    viewModelScope.launch {
      _isPreparingSample.value = true
      _videoState.value =
        VideoEditorState(
          title = "山路延时水印视频",
          isSampleVideo = true,
          processing = ProcessingStatus(isProcessing = true, progress = 0.05f, label = "正在合成演示视频..."),
        )
      _currentScreen.value = AppScreen.VideoEditor

      val res =
        DemoMediaGenerator.getOrCreateSampleVideo(app) { p ->
          _videoState.update {
            it.copy(
              processing =
                ProcessingStatus(
                  isProcessing = true,
                  progress = p * 0.95f,
                  label = "正在合成 4 秒 MP4 示例...",
                )
            )
          }
        }
      _isPreparingSample.value = false

      val file = res.getOrNull()
      if (file == null) {
        _snackbarMessage.value = res.exceptionOrNull()?.message ?: "示例视频合成失败"
        _currentScreen.value = AppScreen.Home
        return@launch
      }
      openVideoFromUri(Uri.fromFile(file), title = "山路延时水印视频", isSample = true)
    }
  }

  fun seekVideoPreview(timeMs: Long) {
    val state = _videoState.value
    val uri = state.sourceUri ?: return
    val clamped = timeMs.coerceIn(0L, state.metadata?.durationMs ?: 0L)
    _videoState.update { it.copy(currentPositionMs = clamped) }

    activeFrameJob?.cancel()
    activeFrameJob =
      viewModelScope.launch {
        val frame = VideoWatermarkProcessor.extractFrame(app, uri, clamped, maxSide = 840)
        if (frame != null) {
          _videoState.update { it.copy(previewFrame = frame) }
        }
      }
  }

  fun setVideoRemovalMode(mode: RemovalMode) {
    _videoState.update { it.copy(removalMode = mode, isShowingResult = false) }
  }

  fun updateVideoTimeRange(startMs: Long, endMs: Long) {
    val maxMs = _videoState.value.metadata?.durationMs ?: return
    val s = startMs.coerceIn(0L, maxMs)
    val e = endMs.coerceIn(s, maxMs)
    _videoState.update { it.copy(rangeStartMs = s, rangeEndMs = e) }
  }

  fun addVideoRegion() {
    val existing = _videoState.value.regions.size
    val offset = (existing % 3) * 0.08f
    val newRegion =
      NormalizedRegion(
        left = (0.12f + offset).coerceIn(0.05f, 0.55f),
        top = (0.12f + offset).coerceIn(0.05f, 0.55f),
        right = (0.48f + offset).coerceIn(0.35f, 0.92f),
        bottom = (0.26f + offset).coerceIn(0.22f, 0.85f),
      )
    _videoState.update {
      it.copy(
        regions = it.regions + newRegion,
        selectedRegionId = newRegion.id,
        isShowingResult = false,
      )
    }
  }

  fun selectVideoRegion(id: String?) {
    _videoState.update { it.copy(selectedRegionId = id) }
  }

  fun updateVideoRegion(updated: NormalizedRegion) {
    val n = updated.normalized()
    if (!n.isValid()) return
    _videoState.update { state ->
      state.copy(
        regions = state.regions.map { if (it.id == n.id) n else it },
        isShowingResult = false,
      )
    }
  }

  fun removeVideoRegion(id: String) {
    _videoState.update { state ->
      val remaining = state.regions.filterNot { it.id == id }
      state.copy(
        regions = remaining,
        selectedRegionId = remaining.lastOrNull()?.id,
        isShowingResult = false,
      )
    }
  }

  fun updateVideoCrop(crop: NormalizedRegion) {
    val n = crop.normalized()
    if (n.width >= 0.25f && n.height >= 0.25f) {
      _videoState.update { it.copy(cropRegion = n, isShowingResult = false) }
    }
  }

  fun backToVideoEditor() {
    _videoState.update { it.copy(isShowingResult = false) }
  }

  fun processCurrentVideo() {
    val state = _videoState.value
    val uri = state.sourceUri ?: return
    val meta = state.metadata ?: return
    if (state.processing.isProcessing) return
    if (state.removalMode != RemovalMode.CROP && state.regions.isEmpty()) {
      _snackbarMessage.value = "请先添加至少一个水印框选区域"
      return
    }

    activeProcessingJob?.cancel()
    activeProcessingJob =
      viewModelScope.launch {
        val outDir = MediaStoreHelper.getProcessedDir(app)
        val outFile = File(outDir, "clear_vid_${System.currentTimeMillis()}.mp4")
        val maxDim = settings.value.videoMaxHeight
        val targetFps = meta.frameRate.coerceIn(15, 24)

        _videoState.update {
          it.copy(
            processing = ProcessingStatus(isProcessing = true, progress = 0.02f, label = "正在初始化视频编码器..."),
          )
        }

        val result =
          VideoWatermarkProcessor.processVideo(
            context = app,
            inputUri = uri,
            outputFile = outFile,
            regions = state.regions,
            crop = state.cropRegion,
            mode = state.removalMode,
            startMs = state.rangeStartMs,
            endMs = state.rangeEndMs,
            targetFps = targetFps,
            maxDimension = maxDim,
            unblendParams =
              AlphaUnblender.UnblendParams(
                strength = state.unblendStrength,
                tone = state.watermarkTone,
              ),
          ) { p, label ->
            _videoState.update {
              it.copy(processing = ProcessingStatus(isProcessing = true, progress = p, label = label))
            }
          }

        if (result.isSuccess) {
          val file = result.getOrThrow()
          val thumbFile = MediaStoreHelper.saveVideoThumbnail(app, file)
          val outMeta = VideoWatermarkProcessor.readMetadata(app, Uri.fromFile(file))

          historyRepo.insert(
            HistoryEntity(
              title = state.title,
              mediaKind = MediaKind.VIDEO.name,
              removalMode = state.removalMode.name,
              outputPath = file.absolutePath,
              thumbnailPath = thumbFile?.absolutePath ?: "",
              width = outMeta?.width ?: meta.width,
              height = outMeta?.height ?: meta.height,
              durationMs = outMeta?.durationMs ?: meta.durationMs,
              fileSizeBytes = file.length(),
              mimeType = "video/mp4",
              extension = "mp4",
            )
          )

          _videoState.update {
            it.copy(
              outputFile = file,
              isShowingResult = true,
              isSavedToGallery = false,
              processing = ProcessingStatus(isProcessing = false, progress = 1f),
            )
          }
          _snackbarMessage.value = "视频去水印完成，可立即播放预览"
          refreshStorageSize()
        } else {
          val msg = result.exceptionOrNull()?.message ?: "视频处理失败"
          _videoState.update { it.copy(processing = ProcessingStatus()) }
          _snackbarMessage.value = msg
        }
      }
  }

  fun cancelProcessing() {
    activeProcessingJob?.cancel()
    _imageState.update { it.copy(processing = ProcessingStatus()) }
    _videoState.update { it.copy(processing = ProcessingStatus()) }
    _snackbarMessage.value = "已取消处理"
  }

  fun saveVideoToGallery() {
    val file = _videoState.value.outputFile ?: return
    viewModelScope.launch {
      val result = MediaStoreHelper.exportVideoToGallery(app, file)
      if (result.isSuccess) {
        _videoState.update { it.copy(isSavedToGallery = true) }
        _snackbarMessage.value = "已保存无水印视频到相册"
      } else {
        _snackbarMessage.value = "保存到相册失败，请重试"
      }
    }
  }

  // ---- History & Settings ----

  fun saveHistoryItemToGallery(item: HistoryEntity) {
    val file = File(item.outputPath)
    if (!file.exists()) {
      _snackbarMessage.value = "本地文件已被清理"
      return
    }
    viewModelScope.launch {
      val res =
        if (item.mediaKind == MediaKind.IMAGE.name) {
          MediaStoreHelper.exportImageToGallery(app, file, item.mimeType, item.extension)
        } else {
          MediaStoreHelper.exportVideoToGallery(app, file)
        }
      _snackbarMessage.value = if (res.isSuccess) "已保存到系统相册" else "保存失败，请重试"
    }
  }

  fun deleteHistoryItem(item: HistoryEntity) {
    viewModelScope.launch {
      historyRepo.delete(item)
      refreshStorageSize()
      _snackbarMessage.value = "已删除记录"
    }
  }

  fun setExportFormat(format: ExportFormat) {
    viewModelScope.launch { prefsRepo.setExportFormat(format) }
  }

  fun setJpegQuality(quality: Int) {
    viewModelScope.launch { prefsRepo.setJpegQuality(quality) }
  }

  fun setDefaultVideoMode(mode: RemovalMode) {
    viewModelScope.launch { prefsRepo.setDefaultVideoMode(mode) }
  }

  fun setVideoMaxHeight(dim: Int) {
    viewModelScope.launch { prefsRepo.setVideoMaxHeight(dim) }
  }

  fun clearTempCache() {
    viewModelScope.launch {
      withContext(Dispatchers.IO) { MediaStoreHelper.clearTempCache(app) }
      refreshStorageSize()
      _snackbarMessage.value = "临时示例缓存已清理"
    }
  }

  fun clearAllHistory() {
    viewModelScope.launch {
      historyRepo.clearAll(historyItems.value)
      refreshStorageSize()
      _snackbarMessage.value = "已清空全部处理记录"
    }
  }

  private fun refreshStorageSize() {
    viewModelScope.launch(Dispatchers.IO) {
      _storageBytes.value = MediaStoreHelper.computeStorageBytes(app)
    }
  }
}
