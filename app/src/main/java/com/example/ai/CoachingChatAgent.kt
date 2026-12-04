package com.example.ai

import android.util.Log
import com.example.physics.LearnedCalibrationProfile
import com.example.physics.RuleCondition
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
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
import java.util.Locale

private const val COACH_TAG = "CoachingChatAgent"
private const val CHAT_PRIMARY_TIMEOUT_MS = 25_000L
private const val CHAT_FALLBACK_TIMEOUT_MS = 35_000L

private val CHAT_TRANSIENT_HTTP_STATUS = Regex("\\b(?:429|503|504)\\b")
private val CHAT_NON_TRANSIENT_HTTP_STATUS = Regex("\\b(?:400|401|403)\\b")
private val CHAT_TRANSIENT_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

data class CoachTurnHistory(
    val isUser: Boolean,
    val text: String
)

data class CoachingChatReply(
    val replyAr: String,
    val shouldApplyUpdate: Boolean,
    val globalNearPowerDelta: Float,
    val globalMidPowerDelta: Float,
    val globalFarPowerDelta: Float,
    val globalArcDelta: Float,
    val hardAngleArcDelta: Float,
    val setPreferWallBank: String,
    val addRule: Boolean,
    val ruleCondition: RuleCondition,
    val ruleTitleAr: String,
    val rulePowerMultiplier: Float,
    val ruleArcMultiplier: Float,
    val ruleAimXOffset: Float,
    val ruleForceWallBank: Boolean?,
    val removeRuleCondition: RuleCondition?
)

class CoachingChatAgent {

    private val coachingSchema = Schema.obj(
        properties = mapOf(
            "replyAr" to Schema.string(
                description = "Friendly, concise Arabic confirmation or coaching explanation (1-3 sentences) addressing the player's exact instruction or feedback."
            ),
            "shouldApplyUpdate" to Schema.boolean(
                description = "True if the user gave an instruction, correction, angle/power tweak, or tactical condition to apply to DunkAim."
            ),
            "globalNearPowerDelta" to Schema.double(
                description = "Additive change to nearPowerScale (-0.18 to +0.18, 0.0 for no change)."
            ),
            "globalMidPowerDelta" to Schema.double(
                description = "Additive change to midPowerScale (-0.18 to +0.18, 0.0 for no change)."
            ),
            "globalFarPowerDelta" to Schema.double(
                description = "Additive change to farPowerScale (-0.18 to +0.18, 0.0 for no change)."
            ),
            "globalArcDelta" to Schema.double(
                description = "Additive change to normal learnedArcScale (-0.20 to +0.20, 0.0 for no change). Positive = higher arc, negative = flatter/lower arc."
            ),
            "hardAngleArcDelta" to Schema.double(
                description = "Additive change to hardAngleArcScale (-0.22 to +0.22, 0.0 for no change)."
            ),
            "setPreferWallBank" to Schema.enumeration(
                values = listOf("keep", "enable", "disable"),
                description = "Whether to keep, enable, or disable preferBankOnBlockedHoop."
            ),
            "addRule" to Schema.boolean(
                description = "True when creating/updating a situational tactical rule (e.g. 'when hoop is high/far/tilted/blocked, throw with X')."
            ),
            "ruleCondition" to Schema.enumeration(
                values = listOf("all", "near", "mid", "far", "high_hoop", "low_hoop", "tilted_any", "tilted_away", "blocked"),
                description = "Condition when the tactical rule triggers."
            ),
            "ruleTitleAr" to Schema.string(
                description = "Short Arabic label (max 6 words) summarizing the conditional rule."
            ),
            "rulePowerMultiplier" to Schema.double(
                description = "Power multiplier applied when ruleCondition matches (0.75 to 1.35, 1.0 = neutral)."
            ),
            "ruleArcMultiplier" to Schema.double(
                description = "Arc height multiplier applied when ruleCondition matches (0.75 to 1.38, 1.0 = neutral)."
            ),
            "ruleAimXOffset" to Schema.double(
                description = "Horizontal aim offset in normalized screen units (-0.05 left to +0.05 right, 0.0 = center pocket)."
            ),
            "ruleForceWallBank" to Schema.enumeration(
                values = listOf("none", "bank", "direct"),
                description = "'bank' forces wall bounce on that condition, 'direct' forces direct shot, 'none' leaves auto physics logic."
            ),
            "removeRuleCondition" to Schema.enumeration(
                values = listOf("none", "all", "near", "mid", "far", "high_hoop", "low_hoop", "tilted_any", "tilted_away", "blocked"),
                description = "Set to a condition ID if the user asked to delete/cancel a rule for that condition; otherwise 'none'."
            )
        )
    )

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = coachingSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val systemPrompt = content {
        text(
            """
            You are the tactical AI coach inside "DunkAim", an Arabic assistant for the mobile basketball game Dunk Shot.
            The player talks to you in Arabic (often Gulf/Saudi/Egyptian/MSA) to teach you situational rules and correct mistakes.
            Examples of player requests and how to translate them into physics & rules:
            1. "لما السلة مسدودة بلوحة اضربها بالجدار" -> addRule=true, ruleCondition="blocked", ruleForceWallBank="bank", setPreferWallBank="enable".
            2. "أنت ترمي قصير في البعيد، زد القوة شوي" -> globalFarPowerDelta=+0.05..+0.08 (or addRule on "far").
            3. "أنت قاعد ترميها عالية زيادة وتضرب فوق، نزل القوس" -> globalArcDelta=-0.06..-0.09 (or ruleArcMultiplier=0.90).
            4. "لما السلة مرتفعة وعالية، ارفع القوس وزد القوة" -> addRule=true, ruleCondition="high_hoop", ruleArcMultiplier=1.12, rulePowerMultiplier=1.06.
            5. "لما تكون السلة مائلة بعيداً ارميها مباشرة بقوس عالي" -> addRule=true, ruleCondition="tilted_away", ruleArcMultiplier=1.14, ruleForceWallBank="direct".
            6. "رميتك تروح يمين شوي، وجه يسار" -> addRule=true, ruleCondition="all", ruleAimXOffset=-0.015 (negative=left, positive=right; keep subtle between -0.04 and +0.04).
            7. "الرمي قريب قوي زيادة" -> globalNearPowerDelta=-0.05.
            8. "احذف قاعدة الجدار" or "امسح قاعدة البعيد" -> removeRuleCondition="blocked" or "far".
            Rules for safe physics calibration:
            - Make incremental, accurate adjustments (0.04 to 0.12) unless the player explicitly says "كثير جداً".
            - When the player asks a question or just chats without giving a correction, set shouldApplyUpdate=false, all deltas=0.0, addRule=false, removeRuleCondition="none", and answer helpfully in Arabic.
            - Respond strictly with valid JSON matching the schema and clear natural Arabic in replyAr.
            """.trimIndent()
        )
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || CHAT_NON_TRANSIENT_HTTP_STATUS.containsMatchIn(msg)) return false
            return CHAT_TRANSIENT_HTTP_STATUS.containsMatchIn(msg) ||
                CHAT_TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun sendChatTurn(
        model: GenerativeModel,
        timeoutMs: Long,
        history: List<Content>,
        promptText: String
    ): String = withTimeout(timeoutMs) {
        val chat = model.startChat(history = history)
        val buffer = StringBuilder()
        chat.sendMessageStream(promptText).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) {
                buffer.append(delta)
            }
        }
        buffer.toString()
    }

    suspend fun sendCoachingInstruction(
        userMessage: String,
        historyTurns: List<CoachTurnHistory>,
        currentProfile: LearnedCalibrationProfile
    ): CoachingChatReply = withContext(Dispatchers.Default) {
        val sdkHistory = historyTurns.takeLast(12).map { turn ->
            content(role = if (turn.isUser) "user" else "model") {
                text(turn.text)
            }
        }

        val activeRulesText = if (currentProfile.customRules.isEmpty()) {
            "none"
        } else {
            currentProfile.customRules.joinToString("; ") { r ->
                "${r.condition.id}: '${r.titleAr}' (power=${r.powerMultiplier}, arc=${r.arcMultiplier}, aimX=${r.aimXOffset}, bank=${r.forceWallBank})"
            }
        }

        val contextualMessage = String.format(
            Locale.US,
            """
            [Current DunkAim Calibration]
            nearPower=%.2f, midPower=%.2f, farPower=%.2f, normalArc=%.2f, hardAngleArc=%.2f, preferWallBank=%b, learningLocked=%b
            Active Custom Rules: %s
            
            Player message:
            %s
            """.trimIndent(),
            currentProfile.nearPowerScale,
            currentProfile.midPowerScale,
            currentProfile.farPowerScale,
            currentProfile.learnedArcScale,
            currentProfile.hardAngleArcScale,
            currentProfile.preferBankOnBlockedHoop,
            currentProfile.learningLocked,
            activeRulesText,
            userMessage.trim()
        )

        val jsonText = try {
            sendChatTurn(
                model = primaryModel,
                timeoutMs = CHAT_PRIMARY_TIMEOUT_MS,
                history = sdkHistory,
                promptText = contextualMessage
            )
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(COACH_TAG, "Primary coaching chat timed out; falling back", e)
            sendChatTurn(
                model = fallbackModel,
                timeoutMs = CHAT_FALLBACK_TIMEOUT_MS,
                history = sdkHistory,
                promptText = contextualMessage
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(COACH_TAG, "Primary coaching chat hit transient error; falling back", e)
            sendChatTurn(
                model = fallbackModel,
                timeoutMs = CHAT_FALLBACK_TIMEOUT_MS,
                history = sdkHistory,
                promptText = contextualMessage
            )
        }

        if (jsonText.isBlank()) {
            throw IllegalStateException("لم يرد المدرب الذكي باستجابة نصية.")
        }

        val json = JSONObject(jsonText)
        fun optFloat(key: String, def: Double, min: Float, max: Float): Float {
            val raw = json.optDouble(key, def).toFloat()
            return if (raw.isNaN()) def.toFloat() else raw.coerceIn(min, max)
        }

        val forceBankStr = json.optString("ruleForceWallBank", "none").trim().lowercase()
        val forceBank: Boolean? = when (forceBankStr) {
            "bank" -> true
            "direct" -> false
            else -> null
        }

        val removeCondStr = json.optString("removeRuleCondition", "none").trim().lowercase()
        val removeCond: RuleCondition? = if (removeCondStr == "none" || removeCondStr.isBlank()) {
            null
        } else {
            RuleCondition.entries.firstOrNull { it.id == removeCondStr }
        }

        val condition = RuleCondition.fromId(json.optString("ruleCondition", "all"))
        val titleAr = json.optString("ruleTitleAr", condition.labelAr)
            .ifBlank { condition.labelAr }

        CoachingChatReply(
            replyAr = json.optString("replyAr", "تم استلام توجيهك وتحديث التعلّم بنجاح."),
            shouldApplyUpdate = json.optBoolean("shouldApplyUpdate", false),
            globalNearPowerDelta = optFloat("globalNearPowerDelta", 0.0, -0.18f, 0.18f),
            globalMidPowerDelta = optFloat("globalMidPowerDelta", 0.0, -0.18f, 0.18f),
            globalFarPowerDelta = optFloat("globalFarPowerDelta", 0.0, -0.18f, 0.18f),
            globalArcDelta = optFloat("globalArcDelta", 0.0, -0.20f, 0.20f),
            hardAngleArcDelta = optFloat("hardAngleArcDelta", 0.0, -0.22f, 0.22f),
            setPreferWallBank = json.optString("setPreferWallBank", "keep").trim().lowercase(),
            addRule = json.optBoolean("addRule", false),
            ruleCondition = condition,
            ruleTitleAr = titleAr,
            rulePowerMultiplier = optFloat("rulePowerMultiplier", 1.0, 0.75f, 1.35f),
            ruleArcMultiplier = optFloat("ruleArcMultiplier", 1.0, 0.75f, 1.38f),
            ruleAimXOffset = optFloat("ruleAimXOffset", 0.0, -0.05f, 0.05f),
            ruleForceWallBank = forceBank,
            removeRuleCondition = removeCond
        )
    }
}
