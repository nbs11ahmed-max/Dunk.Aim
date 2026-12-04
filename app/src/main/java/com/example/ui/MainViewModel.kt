package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.GameplayVideoLearner
import com.example.ai.VideoLearningResult
import com.example.ai.VisionAimAnalyzer
import com.example.data.OverlayRuntimeSnapshot
import com.example.data.OverlayRuntimeState
import com.example.data.OverlaySettingsRepository
import com.example.overlay.AutoThrowAccessibilityService
import com.example.physics.AimDetectionResult
import com.example.physics.DetectionEngineMode
import com.example.physics.LearnedCalibrationProfile
import com.example.physics.OverlaySettings
import com.example.physics.TrajectoryColorOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "MainViewModel"

sealed interface ScreenshotAnalysisUiState {
    data object Idle : ScreenshotAnalysisUiState
    data class Loading(val bitmap: Bitmap) : ScreenshotAnalysisUiState
    data class Success(
        val bitmap: Bitmap,
        val detection: AimDetectionResult,
        val durationMs: Long
    ) : ScreenshotAnalysisUiState
    data class Error(
        val bitmap: Bitmap?,
        val message: String
    ) : ScreenshotAnalysisUiState
}

sealed interface VideoLearningUiState {
    data object Idle : VideoLearningUiState
    data class Analyzing(
        val progress: Float,
        val stageLabel: String
    ) : VideoLearningUiState
    data class Success(
        val result: VideoLearningResult
    ) : VideoLearningUiState
    data class Error(
        val message: String
    ) : VideoLearningUiState
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = OverlaySettingsRepository(application.applicationContext)
    private val visionAnalyzer = VisionAimAnalyzer()
    private val videoLearner = GameplayVideoLearner(application.applicationContext, visionAnalyzer)

    val settings: StateFlow<OverlaySettings> = settingsRepository.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = OverlaySettings()
        )

    val learnedProfile: StateFlow<LearnedCalibrationProfile> = settingsRepository.learnedProfileFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = LearnedCalibrationProfile()
        )

    val runtimeState: StateFlow<OverlayRuntimeSnapshot> = OverlayRuntimeState.state
    val isAutoThrowReady: StateFlow<Boolean> = AutoThrowAccessibilityService.isConnected

    private val _screenshotState = MutableStateFlow<ScreenshotAnalysisUiState>(ScreenshotAnalysisUiState.Idle)
    val screenshotState: StateFlow<ScreenshotAnalysisUiState> = _screenshotState.asStateFlow()

    private val _videoLearningState = MutableStateFlow<VideoLearningUiState>(VideoLearningUiState.Idle)
    val videoLearningState: StateFlow<VideoLearningUiState> = _videoLearningState.asStateFlow()

    fun updateGravityScale(value: Float) {
        viewModelScope.launch { settingsRepository.updateGravityScale(value) }
    }

    fun updatePullBackMultiplier(value: Float) {
        viewModelScope.launch { settingsRepository.updatePullBackMultiplier(value) }
    }

    fun updateLineOpacity(value: Float) {
        viewModelScope.launch { settingsRepository.updateLineOpacity(value) }
    }

    fun updateStrokeWidth(value: Float) {
        viewModelScope.launch { settingsRepository.updateStrokeWidth(value) }
    }

    fun updateColor(option: TrajectoryColorOption) {
        viewModelScope.launch { settingsRepository.updateColor(option) }
    }

    fun updateAutoScanEnabled(enabled: Boolean) {
        if (enabled) {
            OverlayRuntimeState.resetAutoCycleState()
        }
        viewModelScope.launch { settingsRepository.updateAutoScanEnabled(enabled) }
    }

    fun updateAutoScanInterval(intervalMs: Long) {
        viewModelScope.launch { settingsRepository.updateAutoScanInterval(intervalMs) }
    }

    fun updateAutoScanMaxCount(maxCount: Int) {
        OverlayRuntimeState.resetAutoCycleState()
        viewModelScope.launch { settingsRepository.updateAutoScanMaxCount(maxCount) }
    }

    fun updateDetectionEngineMode(mode: DetectionEngineMode) {
        viewModelScope.launch { settingsRepository.updateDetectionEngineMode(mode) }
    }

    fun updateAutoThrowEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateAutoThrowEnabled(enabled) }
    }

    fun updateLearningModeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                settingsRepository.updateAutoScanEnabled(false)
            }
            settingsRepository.updateLearningModeEnabled(enabled)
        }
    }

    fun updateThrowPowerScale(value: Float) {
        viewModelScope.launch { settingsRepository.updateThrowPowerScale(value) }
    }

    fun updateShowPullBackGuide(show: Boolean) {
        viewModelScope.launch { settingsRepository.updateShowPullBackGuide(show) }
    }

    fun updateShowLandingReticle(show: Boolean) {
        viewModelScope.launch { settingsRepository.updateShowLandingReticle(show) }
    }

    fun updatePreferBankOnBlockedHoop(preferBank: Boolean) {
        viewModelScope.launch {
            settingsRepository.updatePreferBankOnBlockedHoop(preferBank)
            OverlayRuntimeState.updateLearnedProfile(
                learnedProfile.value.copy(preferBankOnBlockedHoop = preferBank)
            )
        }
    }

    fun analyzeGameplayVideo(uri: Uri) {
        if (_videoLearningState.value is VideoLearningUiState.Analyzing) return
        viewModelScope.launch {
            _videoLearningState.value = VideoLearningUiState.Analyzing(
                progress = 0.03f,
                stageLabel = "جاري فتح ملف الفيديو..."
            )
            try {
                val result = videoLearner.analyzeVideo(
                    uri = uri,
                    settings = settings.value,
                    currentProfile = learnedProfile.value,
                    onProgress = { progress, stageLabel ->
                        _videoLearningState.value = VideoLearningUiState.Analyzing(progress, stageLabel)
                    }
                )
                settingsRepository.saveLearnedProfile(result.updatedProfile)
                OverlayRuntimeState.updateLearnedProfile(
                    profile = result.updatedProfile,
                    note = "تم التعلّم من الفيديو 🎬: ${result.shotsExtracted} رمية"
                )
                _videoLearningState.value = VideoLearningUiState.Success(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gameplay video learning failed", e)
                _videoLearningState.value = VideoLearningUiState.Error(
                    e.localizedMessage ?: "تعذر تحليل ملف الفيديو."
                )
            }
        }
    }

    fun resetLearnedProfile() {
        viewModelScope.launch {
            settingsRepository.resetLearnedProfile()
            OverlayRuntimeState.updateLearnedProfile(LearnedCalibrationProfile())
            _videoLearningState.value = VideoLearningUiState.Idle
        }
    }

    fun resetDefaults() {
        viewModelScope.launch { settingsRepository.resetDefaults() }
    }

    fun analyzeSelectedScreenshot(uri: Uri) {
        viewModelScope.launch {
            var loadedBitmap: Bitmap? = null
            try {
                loadedBitmap = decodeBitmapFromUri(uri)
                if (loadedBitmap == null) {
                    _screenshotState.value = ScreenshotAnalysisUiState.Error(
                        bitmap = null,
                        message = "تعذر قراءة الصورة المختارة."
                    )
                    return@launch
                }

                _screenshotState.value = ScreenshotAnalysisUiState.Loading(loadedBitmap)
                val startMs = System.currentTimeMillis()
                val detection = visionAnalyzer.analyzeScreenshot(loadedBitmap)
                val durationMs = System.currentTimeMillis() - startMs

                _screenshotState.value = ScreenshotAnalysisUiState.Success(
                    bitmap = loadedBitmap,
                    detection = detection,
                    durationMs = durationMs
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Screenshot analysis failed", e)
                _screenshotState.value = ScreenshotAnalysisUiState.Error(
                    bitmap = loadedBitmap,
                    message = e.localizedMessage ?: "حدث خطأ أثناء تحليل الصورة."
                )
            }
        }
    }

    fun applyScreenshotResultToOverlay(detection: AimDetectionResult, durationMs: Long) {
        OverlayRuntimeState.applyDetection(detection, durationMs)
    }

    private suspend fun decodeBitmapFromUri(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        val resolver = getApplication<Application>().contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(resolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
            }
        } else {
            @Suppress("DEPRECATION")
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            }
        }
    }
}
