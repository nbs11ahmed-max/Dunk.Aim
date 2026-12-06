package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.physics.LearnedCalibrationProfile
import com.example.physics.RuleCondition
import com.example.ui.CoachChatMessage
import com.example.ui.CoachingChatUiState
import com.example.ui.theme.AlertRose
import com.example.ui.theme.CourtCard
import com.example.ui.theme.CourtCardElevated
import com.example.ui.theme.CourtOutline
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.MatrixGreen
import com.example.ui.theme.MidnightCourt
import com.example.ui.theme.NeonOrange
import com.example.ui.theme.WarmAmber
import java.util.Locale

private val QUICK_COACH_PROMPTS = listOf(
    "لما السلة مسدودة بلوحة اضربها بالجدار",
    "رميك بالبعيد قصير، زِد قوة البعيد شوي",
    "القوس عالي زيادة وينزل فوق السلة، نزّله",
    "لما السلة مرتفعة وعالية ارفع القوس وزِد القوة",
    "أنت ترمي يمين شوي، وجّه يسار"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CoachChatScreen(
    chatState: CoachingChatUiState,
    learnedProfile: LearnedCalibrationProfile,
    onSendMessage: (String) -> Unit,
    onAddManualRule: (RuleCondition, String, Float, Float, Float, Boolean?) -> Unit,
    onToggleLearningLocked: (Boolean) -> Unit,
    onRemoveRule: (String) -> Unit,
    onClearChat: () -> Unit,
    onBackToHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBackToHome)

    var inputText by rememberSaveable { mutableStateOf("") }
    var showManualRuleDialog by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(chatState.messages.size) {
        if (chatState.messages.isNotEmpty()) {
            listState.animateScrollToItem(chatState.messages.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top Lock & Tactical Rules Header Card
            Card(
                colors = CardDefaults.cardColors(containerColor = CourtCard),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (learnedProfile.learningLocked) WarmAmber.copy(alpha = 0.6f) else CyberCyan.copy(alpha = 0.35f)
                ),
                shape = MaterialTheme.shapes.large
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (learnedProfile.learningLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                                contentDescription = null,
                                tint = if (learnedProfile.learningLocked) WarmAmber else CyberCyan
                            )
                            Column {
                                Text(
                                    text = if (learnedProfile.learningLocked) {
                                        "التعلّم مثبّت ومقفل 🔒"
                                    } else {
                                        "التعلّم التلقائي مفتوح 🔓"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (learnedProfile.learningLocked) WarmAmber else CyberCyan,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (learnedProfile.learningLocked) {
                                        "لا يتغير تلقائياً أثناء اللعب — أوامرك هنا تُنفّذ مباشرة"
                                    } else {
                                        "قوس: ${String.format(Locale.US, "%.2fx", learnedProfile.learnedArcScale)} • قوة: ${String.format(Locale.US, "%.2f/%.2f/%.2f", learnedProfile.nearPowerScale, learnedProfile.midPowerScale, learnedProfile.farPowerScale)}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(
                                checked = learnedProfile.learningLocked,
                                onCheckedChange = onToggleLearningLocked,
                                modifier = Modifier.testTag("chat_learning_lock_switch"),
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color(0xFF1F1400),
                                    checkedTrackColor = WarmAmber
                                )
                            )
                            IconButton(
                                onClick = onClearChat,
                                enabled = !chatState.isSending,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("clear_coach_chat_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = "مسح المحادثة",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    FilledTonalButton(
                        onClick = { showManualRuleDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("manual_rule_button"),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "إضافة قاعدة يدوية ⚡ (بدون نت)",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    if (learnedProfile.customRules.isNotEmpty()) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            learnedProfile.customRules.forEach { rule ->
                                InputChip(
                                    selected = true,
                                    onClick = { onRemoveRule(rule.id) },
                                    label = {
                                        Text(
                                            text = "${rule.condition.labelAr}: ${rule.titleAr}",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    trailingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "حذف القاعدة",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    colors = InputChipDefaults.inputChipColors(
                                        selectedContainerColor = MatrixGreen.copy(alpha = 0.14f),
                                        selectedLabelColor = MatrixGreen,
                                        selectedTrailingIconColor = MatrixGreen
                                    ),
                                    modifier = Modifier.testTag("rule_chip_${rule.condition.id}")
                                )
                            }
                        }
                    }
                }
            }

            // Quick coaching suggestion chips
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 2.dp)
            ) {
                items(QUICK_COACH_PROMPTS) { prompt ->
                    AssistChip(
                        onClick = {
                            if (!chatState.isSending) {
                                onSendMessage(prompt)
                            }
                        },
                        enabled = !chatState.isSending,
                        label = {
                            Text(
                                text = prompt,
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = CourtCardElevated,
                            labelColor = MaterialTheme.colorScheme.onSurface
                        ),
                        border = BorderStroke(1.dp, CourtOutline)
                    )
                }
            }

            // Chat Message List
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(chatState.messages, key = { it.id }) { msg ->
                    ChatMessageBubble(msg = msg)
                }

                if (chatState.isSending) {
                    item(key = "typing") {
                        Surface(
                            color = CourtCard,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, CyberCyan.copy(alpha = 0.35f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = CyberCyan
                                )
                                Text(
                                    text = "جاري تحليل توجيهك وضبط قواعد التصويب...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = CyberCyan
                                )
                            }
                        }
                    }
                }
            }

            // Message Composer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("coach_chat_input"),
                    placeholder = {
                        Text(
                            text = "اكتب قاعدة أو تصحيح (مثال: لما السلة بعيدة زد القوة)...",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    maxLines = 3,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (inputText.isNotBlank() && !chatState.isSending) {
                                val msg = inputText
                                inputText = ""
                                onSendMessage(msg)
                            }
                        }
                    ),
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CyberCyan,
                        unfocusedBorderColor = CourtOutline,
                        focusedContainerColor = CourtCard,
                        unfocusedContainerColor = CourtCard
                    )
                )

                FilledIconButton(
                    onClick = {
                        if (inputText.isNotBlank() && !chatState.isSending) {
                            val msg = inputText
                            inputText = ""
                            onSendMessage(msg)
                        }
                    },
                    enabled = inputText.isNotBlank() && !chatState.isSending,
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("coach_chat_send_button"),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = NeonOrange,
                        contentColor = Color(0xFF1A0900),
                        disabledContainerColor = CourtCardElevated
                    )
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "إرسال التوجيه للمدرب"
                    )
                }
            }
        }
    }

    if (showManualRuleDialog) {
        ManualTacticalRuleDialog(
            onDismiss = { showManualRuleDialog = false },
            onSave = { cond, title, power, arc, aimOffset, wallBank ->
                onAddManualRule(cond, title, power, arc, aimOffset, wallBank)
                showManualRuleDialog = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManualTacticalRuleDialog(
    onDismiss: () -> Unit,
    onSave: (RuleCondition, String, Float, Float, Float, Boolean?) -> Unit
) {
    var selectedCondition by remember { mutableStateOf(RuleCondition.BLOCKED_BACKBOARD) }
    var ruleTitle by remember { mutableStateOf("") }
    var powerMult by remember { mutableFloatStateOf(1.0f) }
    var arcMult by remember { mutableFloatStateOf(1.0f) }
    var aimOffset by remember { mutableFloatStateOf(0f) }
    var wallMode by remember { mutableStateOf<Boolean?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CourtCard,
        title = {
            Text(
                text = "إضافة قاعدة تصويب يدوية ⚡",
                style = MaterialTheme.typography.titleMedium,
                color = CyberCyan,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "اختر حالة السلة:",
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    RuleCondition.entries.forEach { cond ->
                        FilterChip(
                            selected = selectedCondition == cond,
                            onClick = { selectedCondition = cond },
                            label = {
                                Text(
                                    text = cond.labelAr,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            modifier = Modifier.testTag("manual_cond_${cond.id}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyberCyan.copy(alpha = 0.22f),
                                selectedLabelColor = CyberCyan
                            )
                        )
                    }
                }

                OutlinedTextField(
                    value = ruleTitle,
                    onValueChange = { ruleTitle = it },
                    label = { Text("اسم القاعدة (اختياري)") },
                    placeholder = { Text("مثال: اضرب بالجدار أو زد القوة") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_rule_title_input")
                )

                Text(
                    text = "قوة الرمي: ${String.format(Locale.US, "%.2fx", powerMult)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeonOrange
                )
                Slider(
                    value = powerMult,
                    onValueChange = { powerMult = it },
                    valueRange = 0.80f..1.25f,
                    colors = SliderDefaults.colors(
                        thumbColor = NeonOrange,
                        activeTrackColor = NeonOrange
                    )
                )

                Text(
                    text = "ارتفاع القوس: ${String.format(Locale.US, "%.2fx", arcMult)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = CyberCyan
                )
                Slider(
                    value = arcMult,
                    onValueChange = { arcMult = it },
                    valueRange = 0.80f..1.35f,
                    colors = SliderDefaults.colors(
                        thumbColor = CyberCyan,
                        activeTrackColor = CyberCyan
                    )
                )

                Text(
                    text = "انحراف التصويب:",
                    style = MaterialTheme.typography.labelMedium
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(-0.025f to "يسار شوي", 0f to "وسط 0", 0.025f to "يمين شوي").forEach { (off, label) ->
                        FilterChip(
                            selected = kotlin.math.abs(aimOffset - off) < 0.005f,
                            onClick = { aimOffset = off },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Text(
                    text = "طريقة الدخول:",
                    style = MaterialTheme.typography.labelMedium
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(null to "تلقائي", true to "جدار 🧱", false to "مباشر").forEach { (mode, label) ->
                        FilterChip(
                            selected = wallMode == mode,
                            onClick = { wallMode = mode },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val effectiveTitle = ruleTitle.trim().ifBlank {
                        when (wallMode) {
                            true -> "ارتداد جدار (${selectedCondition.labelAr})"
                            false -> "قوس مباشر (${selectedCondition.labelAr})"
                            null -> String.format(
                                Locale.US,
                                "قوة %.2fx • قوس %.2fx",
                                powerMult,
                                arcMult
                            )
                        }
                    }
                    onSave(
                        selectedCondition,
                        effectiveTitle,
                        powerMult,
                        arcMult,
                        aimOffset,
                        wallMode
                    )
                },
                modifier = Modifier.testTag("save_manual_rule_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MatrixGreen,
                    contentColor = Color(0xFF002210)
                )
            ) {
                Text("حفظ القاعدة ✓")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء")
            }
        }
    )
}

@Composable
private fun ChatMessageBubble(msg: CoachChatMessage) {
    val alignment = if (msg.isUser) Alignment.End else Alignment.Start
    val containerColor = when {
        msg.isError -> AlertRose.copy(alpha = 0.14f)
        msg.isUser -> NeonOrange.copy(alpha = 0.18f)
        else -> CourtCard
    }
    val borderColor = when {
        msg.isError -> AlertRose.copy(alpha = 0.55f)
        msg.isUser -> NeonOrange.copy(alpha = 0.55f)
        else -> CyberCyan.copy(alpha = 0.28f)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment
    ) {
        Surface(
            color = containerColor,
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (msg.isUser) 18.dp else 4.dp,
                bottomEnd = if (msg.isUser) 4.dp else 18.dp
            ),
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.widthIn(max = 520.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!msg.isUser && !msg.isError) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Psychology,
                            contentDescription = null,
                            tint = CyberCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "مدرب DunkAim",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyberCyan,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = msg.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (msg.isError) AlertRose else MaterialTheme.colorScheme.onSurface
                )

                if (!msg.appliedBadge.isNullOrBlank()) {
                    Surface(
                        color = MatrixGreen.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MatrixGreen.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = msg.appliedBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MatrixGreen,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    }
}
