package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.physics.AimDetectionResult
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.math.roundToInt

private const val TAG = "VisionAimAnalyzer"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val MAX_ANALYSIS_WIDTH = 640

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

class VisionAimAnalyzer {

    private val aimSchema = Schema.obj(
        properties = mapOf(
            "gameDetected" to Schema.boolean(
                description = "True if a basketball slingshot / Dunk Shot style game with a ball and hoop is visible on screen."
            ),
            "ballX" to Schema.double(
                description = "Normalized horizontal X center of the basketball (0.0 left edge to 1.0 right edge)."
            ),
            "ballY" to Schema.double(
                description = "Normalized vertical Y center of the basketball (0.0 top edge to 1.0 bottom edge)."
            ),
            "hoopX" to Schema.double(
                description = "Normalized horizontal X center of the NEXT EMPTY TARGET hoop rim opening (not the hoop currently holding the ball)."
            ),
            "hoopY" to Schema.double(
                description = "Normalized vertical Y center of the NEXT EMPTY TARGET hoop rim opening."
            ),
            "hoopAngleDeg" to Schema.double(
                description = "Estimated tilt angle of the target hoop rim in degrees (-40 to +40, 0 if horizontal)."
            ),
            "recommendedArcHeight" to Schema.double(
                description = "Recommended arc lift multiplier between 0.5 and 1.4 (use higher values around 1.0-1.3 if the hoop is angled, guarded, or elevated)."
            ),
            "confidence" to Schema.double(
                description = "Detection confidence from 0.0 to 1.0."
            ),
            "shotNote" to Schema.string(
                description = "Short tactical Arabic tip (max 8 words) describing the shot angle or height."
            )
        )
    )

    private fun aimConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = aimSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val systemPrompt = content {
        text(
            """
            You are a precision computer-vision detector for the mobile game "Dunk Shot".
            In Dunk Shot, two basketball hoops are visible on screen:
            - The OCCUPIED SOURCE HOOP holds the basketball sitting inside its white net (often deep inside the net partially covered by white mesh strings; its rim is usually gray, or red-orange at score 0).
            - The EMPTY TARGET HOOP has NO ball inside its net, features a BRIGHT RED-ORANGE oval rim and an empty white net (it may have a floating yellow star above it or a vertical red backboard bar beside it).
            Locate carefully:
            1. ballX, ballY: exact normalized [0.0..1.0] center of the basketball inside the occupied source hoop (look closely behind white net strings if tucked deep in the basket).
            2. hoopX, hoopY: exact normalized [0.0..1.0] center of the COMPLETELY EMPTY TARGET HOOP's red-orange oval rim opening (NEVER pick the hoop holding the ball, NEVER pick the net bottom, star, or backboard).
            3. Ignore any floating assistant pill menu or circular eye button on the side/edge of the screen (DunkGuide overlay), ignore top HUD elements (pause icon, score number, top-right star counter), and ignore aiming dots.
            4. Estimate hoopAngleDeg (-40 to +40 degrees) where 0 is flat horizontal.
            5. Provide a concise Arabic tactical note in shotNote (max 8 words).
            If no Dunk Shot / basketball hoop game scene is visible, set gameDetected=false and confidence=0.0.
            """.trimIndent()
        )
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = aimConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = aimConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary vision model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary vision model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun analyzeScreenshot(sourceBitmap: Bitmap): AimDetectionResult =
        withContext(Dispatchers.Default) {
            val resized = downscaleForVision(sourceBitmap)
            try {
                val prompt = content {
                    image(resized)
                    text(
                        "Locate the basketball center (ballX, ballY) and the empty target hoop rim center (hoopX, hoopY) in normalized [0..1] coordinates."
                    )
                }

                val jsonString = runWithFallback { model ->
                    val buffer = StringBuilder()
                    model.generateContentStream(prompt).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) {
                            buffer.append(delta)
                        }
                    }
                    buffer.toString()
                }

                if (jsonString.isBlank()) {
                    throw IllegalStateException("أرجع نموذج الرؤية استجابة فارغة.")
                }

                val json = JSONObject(jsonString)
                AimDetectionResult(
                    gameDetected = json.optBoolean("gameDetected", false),
                    ballX = json.optDouble("ballX", 0.28).toFloat(),
                    ballY = json.optDouble("ballY", 0.68).toFloat(),
                    hoopX = json.optDouble("hoopX", 0.72).toFloat(),
                    hoopY = json.optDouble("hoopY", 0.38).toFloat(),
                    hoopAngleDeg = json.optDouble("hoopAngleDeg", 0.0).toFloat(),
                    recommendedArcHeight = json.optDouble("recommendedArcHeight", 0.85).toFloat(),
                    confidence = json.optDouble("confidence", 0.0).toFloat(),
                    shotNote = json.optString("shotNote", "")
                )
            } finally {
                if (resized !== sourceBitmap && !resized.isRecycled) {
                    resized.recycle()
                }
            }
        }

    private fun downscaleForVision(bitmap: Bitmap): Bitmap {
        if (bitmap.width <= MAX_ANALYSIS_WIDTH) return bitmap
        val ratio = MAX_ANALYSIS_WIDTH.toFloat() / bitmap.width.toFloat()
        val targetHeight = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, MAX_ANALYSIS_WIDTH, targetHeight, true)
    }
}
