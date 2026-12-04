package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.physics.DetectionEngineMode
import com.example.physics.LearnedCalibrationProfile
import com.example.physics.OverlaySettings
import com.example.physics.TrajectoryColorOption
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "dunkguide_prefs")

class OverlaySettingsRepository(private val context: Context) {

    private object Keys {
        val GRAVITY_SCALE = floatPreferencesKey("gravity_scale")
        val PULLBACK_MULTIPLIER = floatPreferencesKey("pullback_multiplier")
        val LINE_OPACITY = floatPreferencesKey("line_opacity")
        val STROKE_WIDTH_DP = floatPreferencesKey("stroke_width_dp")
        val COLOR_ID = stringPreferencesKey("color_id")
        val AUTO_SCAN_ENABLED = booleanPreferencesKey("auto_scan_enabled")
        val AUTO_SCAN_INTERVAL_MS = longPreferencesKey("auto_scan_interval_ms")
        val AUTO_SCAN_MAX_COUNT = intPreferencesKey("auto_scan_max_count")
        val DETECTION_ENGINE_MODE = stringPreferencesKey("detection_engine_mode")
        val AUTO_THROW_ENABLED = booleanPreferencesKey("auto_throw_enabled")
        val LEARNING_MODE_ENABLED = booleanPreferencesKey("learning_mode_enabled")
        val THROW_POWER_SCALE = floatPreferencesKey("throw_power_scale")
        val SHOW_PULLBACK_GUIDE = booleanPreferencesKey("show_pullback_guide")
        val SHOW_LANDING_RETICLE = booleanPreferencesKey("show_landing_reticle")

        // Persistent offline learning & self-calibration memory
        val LEARNED_NEAR_POWER = floatPreferencesKey("learned_near_power")
        val LEARNED_MID_POWER = floatPreferencesKey("learned_mid_power")
        val LEARNED_FAR_POWER = floatPreferencesKey("learned_far_power")
        val LEARNED_ARC_SCALE = floatPreferencesKey("learned_arc_scale")
        val HARD_ANGLE_ARC_SCALE = floatPreferencesKey("hard_angle_arc_scale")
        val PREFER_BANK_ON_BLOCKED = booleanPreferencesKey("prefer_bank_on_blocked")
        val BANK_SHOTS_OBSERVED = intPreferencesKey("bank_shots_observed")
        val VIDEO_SHOTS_LEARNED = intPreferencesKey("video_shots_learned")
        val LAST_VIDEO_SUMMARY_AR = stringPreferencesKey("last_video_summary_ar")
        val TOTAL_AUTO_SCORES = intPreferencesKey("total_auto_scores")
        val TOTAL_AUTO_CORRECTIONS = intPreferencesKey("total_auto_corrections")
        val HUMAN_SHOTS_LEARNED = intPreferencesKey("human_shots_learned")
        val CALIBRATION_SCHEMA_VERSION = intPreferencesKey("calibration_schema_version")
    }

    companion object {
        private const val CURRENT_CALIBRATION_SCHEMA = 2
    }

    val settingsFlow: Flow<OverlaySettings> = context.dataStore.data.map { prefs ->
        OverlaySettings(
            gravityScale = prefs[Keys.GRAVITY_SCALE] ?: 1.0f,
            pullBackMultiplier = prefs[Keys.PULLBACK_MULTIPLIER] ?: 1.0f,
            lineOpacity = prefs[Keys.LINE_OPACITY] ?: 0.72f,
            strokeWidthDp = prefs[Keys.STROKE_WIDTH_DP] ?: 4.5f,
            colorOption = TrajectoryColorOption.fromId(prefs[Keys.COLOR_ID]),
            autoScanEnabled = prefs[Keys.AUTO_SCAN_ENABLED] ?: false,
            autoScanIntervalMs = prefs[Keys.AUTO_SCAN_INTERVAL_MS] ?: 650L,
            autoScanMaxCount = prefs[Keys.AUTO_SCAN_MAX_COUNT] ?: 2,
            detectionEngineMode = DetectionEngineMode.fromId(prefs[Keys.DETECTION_ENGINE_MODE]),
            autoThrowEnabled = prefs[Keys.AUTO_THROW_ENABLED] ?: false,
            learningModeEnabled = prefs[Keys.LEARNING_MODE_ENABLED] ?: false,
            throwPowerScale = prefs[Keys.THROW_POWER_SCALE] ?: 1.0f,
            showPullBackGuide = prefs[Keys.SHOW_PULLBACK_GUIDE] ?: false,
            showLandingReticle = prefs[Keys.SHOW_LANDING_RETICLE] ?: true
        )
    }

    val learnedProfileFlow: Flow<LearnedCalibrationProfile> = context.dataStore.data.map { prefs ->
        val schema = prefs[Keys.CALIBRATION_SCHEMA_VERSION] ?: 1
        if (schema < CURRENT_CALIBRATION_SCHEMA) {
            LearnedCalibrationProfile()
        } else {
            LearnedCalibrationProfile(
                nearPowerScale = (prefs[Keys.LEARNED_NEAR_POWER] ?: 1.0f).coerceIn(0.72f, 1.38f),
                midPowerScale = (prefs[Keys.LEARNED_MID_POWER] ?: 1.0f).coerceIn(0.72f, 1.38f),
                farPowerScale = (prefs[Keys.LEARNED_FAR_POWER] ?: 1.0f).coerceIn(0.72f, 1.38f),
                learnedArcScale = (prefs[Keys.LEARNED_ARC_SCALE] ?: 1.0f).coerceIn(0.70f, 1.42f),
                hardAngleArcScale = (prefs[Keys.HARD_ANGLE_ARC_SCALE] ?: 1.0f).coerceIn(0.75f, 1.45f),
                preferBankOnBlockedHoop = prefs[Keys.PREFER_BANK_ON_BLOCKED] ?: false,
                bankShotsObserved = prefs[Keys.BANK_SHOTS_OBSERVED] ?: 0,
                videoShotsLearned = prefs[Keys.VIDEO_SHOTS_LEARNED] ?: 0,
                lastVideoSummaryAr = prefs[Keys.LAST_VIDEO_SUMMARY_AR] ?: "",
                totalAutoScores = prefs[Keys.TOTAL_AUTO_SCORES] ?: 0,
                totalAutoCorrections = prefs[Keys.TOTAL_AUTO_CORRECTIONS] ?: 0,
                humanShotsLearned = prefs[Keys.HUMAN_SHOTS_LEARNED] ?: 0
            )
        }
    }

    suspend fun updateGravityScale(value: Float) {
        context.dataStore.edit { it[Keys.GRAVITY_SCALE] = value.coerceIn(0.55f, 1.85f) }
    }

    suspend fun updatePullBackMultiplier(value: Float) {
        context.dataStore.edit { it[Keys.PULLBACK_MULTIPLIER] = value.coerceIn(0.55f, 1.65f) }
    }

    suspend fun updateLineOpacity(value: Float) {
        context.dataStore.edit { it[Keys.LINE_OPACITY] = value.coerceIn(0.20f, 0.95f) }
    }

    suspend fun updateStrokeWidth(value: Float) {
        context.dataStore.edit { it[Keys.STROKE_WIDTH_DP] = value.coerceIn(2.0f, 8.0f) }
    }

    suspend fun updateColor(option: TrajectoryColorOption) {
        context.dataStore.edit { it[Keys.COLOR_ID] = option.id }
    }

    suspend fun updateAutoScanEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SCAN_ENABLED] = enabled }
    }

    suspend fun updateAutoScanInterval(intervalMs: Long) {
        context.dataStore.edit { it[Keys.AUTO_SCAN_INTERVAL_MS] = intervalMs.coerceIn(400L, 4000L) }
    }

    suspend fun updateAutoScanMaxCount(maxCount: Int) {
        context.dataStore.edit { it[Keys.AUTO_SCAN_MAX_COUNT] = maxCount.coerceIn(0, 10) }
    }

    suspend fun updateDetectionEngineMode(mode: DetectionEngineMode) {
        context.dataStore.edit { it[Keys.DETECTION_ENGINE_MODE] = mode.id }
    }

    suspend fun updateAutoThrowEnabled(enabled: Boolean) {
        context.dataStore.edit {
            it[Keys.AUTO_THROW_ENABLED] = enabled
            if (enabled) {
                it[Keys.LEARNING_MODE_ENABLED] = false
            }
        }
    }

    suspend fun updateLearningModeEnabled(enabled: Boolean) {
        context.dataStore.edit {
            it[Keys.LEARNING_MODE_ENABLED] = enabled
            if (enabled) {
                it[Keys.AUTO_THROW_ENABLED] = false
            }
        }
    }

    suspend fun updateThrowPowerScale(value: Float) {
        context.dataStore.edit { it[Keys.THROW_POWER_SCALE] = value.coerceIn(0.55f, 1.60f) }
    }

    suspend fun updateShowPullBackGuide(show: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_PULLBACK_GUIDE] = show }
    }

    suspend fun updateShowLandingReticle(show: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_LANDING_RETICLE] = show }
    }

    suspend fun updatePreferBankOnBlockedHoop(preferBank: Boolean) {
        context.dataStore.edit {
            it[Keys.CALIBRATION_SCHEMA_VERSION] = CURRENT_CALIBRATION_SCHEMA
            it[Keys.PREFER_BANK_ON_BLOCKED] = preferBank
        }
    }

    suspend fun saveLearnedProfile(profile: LearnedCalibrationProfile) {
        context.dataStore.edit { prefs ->
            prefs[Keys.CALIBRATION_SCHEMA_VERSION] = CURRENT_CALIBRATION_SCHEMA
            prefs[Keys.LEARNED_NEAR_POWER] = profile.nearPowerScale.coerceIn(0.72f, 1.38f)
            prefs[Keys.LEARNED_MID_POWER] = profile.midPowerScale.coerceIn(0.72f, 1.38f)
            prefs[Keys.LEARNED_FAR_POWER] = profile.farPowerScale.coerceIn(0.72f, 1.38f)
            prefs[Keys.LEARNED_ARC_SCALE] = profile.learnedArcScale.coerceIn(0.70f, 1.42f)
            prefs[Keys.HARD_ANGLE_ARC_SCALE] = profile.hardAngleArcScale.coerceIn(0.75f, 1.45f)
            prefs[Keys.PREFER_BANK_ON_BLOCKED] = profile.preferBankOnBlockedHoop
            prefs[Keys.BANK_SHOTS_OBSERVED] = profile.bankShotsObserved.coerceAtLeast(0)
            prefs[Keys.VIDEO_SHOTS_LEARNED] = profile.videoShotsLearned.coerceAtLeast(0)
            prefs[Keys.LAST_VIDEO_SUMMARY_AR] = profile.lastVideoSummaryAr
            prefs[Keys.TOTAL_AUTO_SCORES] = profile.totalAutoScores.coerceAtLeast(0)
            prefs[Keys.TOTAL_AUTO_CORRECTIONS] = profile.totalAutoCorrections.coerceAtLeast(0)
            prefs[Keys.HUMAN_SHOTS_LEARNED] = profile.humanShotsLearned.coerceAtLeast(0)
        }
    }

    suspend fun resetLearnedProfile() {
        saveLearnedProfile(LearnedCalibrationProfile())
    }

    suspend fun resetDefaults() {
        context.dataStore.edit { prefs ->
            prefs.remove(Keys.GRAVITY_SCALE)
            prefs.remove(Keys.PULLBACK_MULTIPLIER)
            prefs.remove(Keys.LINE_OPACITY)
            prefs.remove(Keys.STROKE_WIDTH_DP)
            prefs.remove(Keys.COLOR_ID)
            prefs.remove(Keys.AUTO_SCAN_ENABLED)
            prefs.remove(Keys.AUTO_SCAN_INTERVAL_MS)
            prefs.remove(Keys.AUTO_SCAN_MAX_COUNT)
            prefs.remove(Keys.DETECTION_ENGINE_MODE)
            prefs.remove(Keys.AUTO_THROW_ENABLED)
            prefs.remove(Keys.LEARNING_MODE_ENABLED)
            prefs.remove(Keys.THROW_POWER_SCALE)
            prefs.remove(Keys.SHOW_PULLBACK_GUIDE)
            prefs.remove(Keys.SHOW_LANDING_RETICLE)
        }
    }
}
