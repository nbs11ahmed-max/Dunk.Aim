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
import com.example.ai.CoachTurnHistory
import com.example.ai.CoachingChatAgent
import com.example.ai.CoachingChatReply
import com.example.ai.GameplayVideoLearner
import com.example.ai.VideoLearningResult
import com.example.ai.VisionAimAnalyzer
import com.example.ai.configureAppCheck
import com.google.firebase.FirebaseApp
import com.example.data.OverlayRuntimeSnapshot
import com.example.data.OverlayRuntimeState
import com.example.data.OverlaySettingsRepository
import com.example.overlay.AutoThrowAccessibilityService
import com.example.physics.AimDetectionResult
import com.example.physics.DetectionEngineMode
import com.example.physics.LearnedCalibrationProfile
import com.example.physics.OverlaySettings
import com.example.physics.TacticalRule
import com.example.physics.TrajectoryColorOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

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

data class CoachChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val appliedBadge: String? = null,
    val isError: Boolean = false
)

data class CoachingChatUiState(
    val messages: List<CoachChatMessage> = listOf(welcomeChatMessage()),
    val isSending: Boolean = false
)

private fun welcomeChatMessage(): CoachChatMessage = CoachChatMessage(
    id = "welcome",
    isUser = false,
    text = "أهلاً بك في شات تدريب DunkAim 💬\nأخبرني بأي أسلوب أو تصحيح تريده مثل: «لما السلة مسدودة اضربها بالجدار» أو «أنت ترمي بعيد قصير، زد القوة» وسأضيفها مباشرة في الرمي والتصويب."
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = OverlaySettingsRepository(application.applicationContext)
    private val visionAnalyzer = VisionAimAnalyzer()
    private val videoLearner = GameplayVideoLearner(application.applicationContext, visionAnalyzer)
    private val coachChatAgent = CoachingChatAgent()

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

    private val _coachChatState = MutableStateFlow(CoachingChatUiState())
    val coachChatState: StateFlow<CoachingChatUiState> = _coachChatState.asStateFlow()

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
            if (enabled && learnedProfile.value.learningLocked) {
                OverlayRuntimeState.setError("التعلّم مثبّت 🔒 — فك التثبيت أولاً لتفعيل التعلّم التلقائي")
                settingsRepository.updateLearningModeEnabled(false)
                return@launch
            }
            if (enabled) {
                settingsRepository.updateAutoScanEnabled(false)
            }
            settingsRepository.updateLearningModeEnabled(enabled)
        }
    }

    fun updateLearningLocked(locked: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateLearningLocked(locked)
            val updated = learnedProfile.value.copy(learningLocked = locked)
            OverlayRuntimeState.updateLearnedProfile(
                profile = updated,
                note = if (locked) {
                    "تم تثبيت التعلّم 🔒 — أسلوبك محمي من أي تغيير تلقائي"
                } else {
                    "تم فك تثبيت التعلّم 🔓 — التعلّم النشط متاح الآن"
                }
            )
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
        if (learnedProfile.value.learningLocked) {
            _videoLearningState.value = VideoLearningUiState.Error(
                "التعلّم مثبّت 🔒 — أوقف التثبيت أولاً حتى لا تتغير إعداداتك المحفوظة."
            )
            return
        }
        viewModelScope.launch {
            _videoLearningState.value = VideoLearningUiState.Analyzing(
                progress = 0.03f,
                stageLabel = "جاري فتح ملف الفيديو..."
            )
            try {
                ensureFirebaseInitialized()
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

    fun sendCoachingMessage(rawInput: String) {
        val text = rawInput.trim()
        if (text.isEmpty() || _coachChatState.value.isSending) return

        val validMessages = _coachChatState.value.messages.filter { it.id != "welcome" && !it.isError }
        val priorHistory = buildList {
            var i = 0
            while (i + 1 < validMessages.size) {
                val u = validMessages[i]
                val m = validMessages[i + 1]
                if (u.isUser && !m.isUser) {
                    add(CoachTurnHistory(isUser = true, text = u.text))
                    add(CoachTurnHistory(isUser = false, text = m.text))
                    i += 2
                } else {
                    i += 1
                }
            }
        }

        val userMsg = CoachChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = true,
            text = text
        )
        _coachChatState.update { state ->
            state.copy(messages = state.messages + userMsg, isSending = true)
        }

        viewModelScope.launch {
            try {
                ensureFirebaseInitialized()
                val reply = coachChatAgent.sendCoachingInstruction(
                    userMessage = text,
                    historyTurns = priorHistory,
                    currentProfile = learnedProfile.value
                )
                val (updatedProfile, appliedBadge) = applyCoachingReply(learnedProfile.value, reply)
                if (appliedBadge != null) {
                    settingsRepository.saveLearnedProfile(updatedProfile)
                    OverlayRuntimeState.updateLearnedProfile(
                        profile = updatedProfile,
                        note = "تحديث شات التدريب 💬: $appliedBadge"
                    )
                }
                val botMsg = CoachChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = reply.replyAr,
                    appliedBadge = appliedBadge
                )
                _coachChatState.update { state ->
                    state.copy(messages = state.messages + botMsg, isSending = false)
                }
            } catch (e: CancellationException) {
                _coachChatState.update { it.copy(isSending = false) }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Coaching chat failed", e)
                val errMsg = CoachChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = e.localizedMessage ?: "تعذر الاتصال بالمدرب الذكي. تأكد من الإنترنت وحاول مرة أخرى.",
                    isError = true
                )
                _coachChatState.update { state ->
                    state.copy(messages = state.messages + errMsg, isSending = false)
                }
            }
        }
    }

    fun removeTacticalRule(ruleId: String) {
        viewModelScope.launch {
            val current = learnedProfile.value
            val updatedRules = current.customRules.filterNot { it.id == ruleId }
            val updated = current.copy(customRules = updatedRules)
            settingsRepository.saveLearnedProfile(updated)
            OverlayRuntimeState.updateLearnedProfile(
                profile = updated,
                note = "تم حذف القاعدة التكتيكية ✓"
            )
        }
    }

    fun clearCoachingChat() {
        if (_coachChatState.value.isSending) return
        _coachChatState.value = CoachingChatUiState()
    }

    private fun applyCoachingReply(
        current: LearnedCalibrationProfile,
        reply: CoachingChatReply
    ): Pair<LearnedCalibrationProfile, String?> {
        if (!reply.shouldApplyUpdate &&
            !reply.addRule &&
            reply.removeRuleCondition == null &&
            abs(reply.globalNearPowerDelta) < 0.005f &&
            abs(reply.globalMidPowerDelta) < 0.005f &&
            abs(reply.globalFarPowerDelta) < 0.005f &&
            abs(reply.globalArcDelta) < 0.005f &&
            abs(reply.hardAngleArcDelta) < 0.005f &&
            reply.setPreferWallBank == "keep"
        ) {
            return current to null
        }

        val badges = mutableListOf<String>()
        var nextRules = current.customRules

        if (reply.removeRuleCondition != null) {
            val beforeCount = nextRules.size
            nextRules = nextRules.filterNot { it.condition == reply.removeRuleCondition }
            if (nextRules.size < beforeCount) {
                badges.add("تم حذف قاعدة (${reply.removeRuleCondition.labelAr})")
            }
        }

        if (reply.addRule) {
            val newRule = TacticalRule(
                id = UUID.randomUUID().toString(),
                condition = reply.ruleCondition,
                titleAr = reply.ruleTitleAr,
                powerMultiplier = reply.rulePowerMultiplier,
                arcMultiplier = reply.ruleArcMultiplier,
                aimXOffset = reply.ruleAimXOffset,
                forceWallBank = reply.ruleForceWallBank
            )
            // Replace existing rule for the same condition or append
            val filtered = nextRules.filterNot { it.condition == newRule.condition }
            nextRules = (filtered + newRule).takeLast(15)
            badges.add("قاعدة [${newRule.condition.labelAr}]: ${newRule.titleAr}")
        }

        val newNear = (current.nearPowerScale + reply.globalNearPowerDelta).coerceIn(0.68f, 1.42f)
        val newMid = (current.midPowerScale + reply.globalMidPowerDelta).coerceIn(0.68f, 1.42f)
        val newFar = (current.farPowerScale + reply.globalFarPowerDelta).coerceIn(0.68f, 1.42f)
        val newArc = (current.learnedArcScale + reply.globalArcDelta).coerceIn(0.65f, 1.50f)
        val newHardArc = (current.hardAngleArcScale + reply.hardAngleArcDelta).coerceIn(0.70f, 1.50f)
        val newPreferBank = when (reply.setPreferWallBank) {
            "enable" -> true
            "disable" -> false
            else -> current.preferBankOnBlockedHoop
        }

        if (abs(newNear - current.nearPowerScale) >= 0.005f ||
            abs(newMid - current.midPowerScale) >= 0.005f ||
            abs(newFar - current.farPowerScale) >= 0.005f
        ) {
            badges.add(
                String.format(
                    Locale.US,
                    "تعديل القوة (%.2f / %.2f / %.2f)",
                    newNear,
                    newMid,
                    newFar
                )
            )
        }
        if (abs(newArc - current.learnedArcScale) >= 0.005f ||
            abs(newHardArc - current.hardAngleArcScale) >= 0.005f
        ) {
            badges.add(
                String.format(
                    Locale.US,
                    "تعديل القوس (%.2fx)",
                    newArc
                )
            )
        }
        if (newPreferBank != current.preferBankOnBlockedHoop) {
            badges.add(if (newPreferBank) "تفعيل رمية الجدار 🧱" else "إيقاف الجدار التلقائي")
        }

        val updated = current.copy(
            nearPowerScale = newNear,
            midPowerScale = newMid,
            farPowerScale = newFar,
            learnedArcScale = newArc,
            hardAngleArcScale = newHardArc,
            preferBankOnBlockedHoop = newPreferBank,
            customRules = nextRules
        )

        val badgeSummary = if (badges.isEmpty()) null else "✓ " + badges.joinToString(" • ")
        return updated to badgeSummary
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
                ensureFirebaseInitialized()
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

    private fun ensureFirebaseInitialized() {
        val ctx = getApplication<Application>().applicationContext
        if (FirebaseApp.getApps(ctx).isEmpty()) {
            configureAppCheck(ctx, null)
        }
        if (FirebaseApp.getApps(ctx).isEmpty()) {
            throw IllegalStateException(
                "إعدادات Firebase غير مضمّنة في نسخة التطبيق المثبتة حالياً — أعد بناء وتحميل الـ APK الجديد بعد التحديث."
            )
        }
    }
}
