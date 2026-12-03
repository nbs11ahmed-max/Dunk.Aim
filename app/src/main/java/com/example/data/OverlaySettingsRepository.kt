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
        val THROW_POWER_SCALE = floatPreferencesKey("throw_power_scale")
        val SHOW_PULLBACK_GUIDE = booleanPreferencesKey("show_pullback_guide")
        val SHOW_LANDING_RETICLE = booleanPreferencesKey("show_landing_reticle")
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
            throwPowerScale = prefs[Keys.THROW_POWER_SCALE] ?: 1.0f,
            showPullBackGuide = prefs[Keys.SHOW_PULLBACK_GUIDE] ?: false,
            showLandingReticle = prefs[Keys.SHOW_LANDING_RETICLE] ?: true
        )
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
        context.dataStore.edit { it[Keys.AUTO_THROW_ENABLED] = enabled }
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

    suspend fun resetDefaults() {
        context.dataStore.edit { it.clear() }
    }
}
