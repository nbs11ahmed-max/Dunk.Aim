package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.physics.DetectionEngineMode
import com.example.physics.FreestyleTrickMode
import com.example.physics.LearnedCalibrationProfile
import com.example.physics.NormalizedPoint
import com.example.physics.OverlaySettings
import com.example.physics.TrajectoryColorOption
import com.example.physics.TrajectorySolver
import com.example.ui.theme.CourtCard
import com.example.ui.theme.CourtCardElevated
import com.example.ui.theme.CourtOutline
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.MatrixGreen
import com.example.ui.theme.MidnightCourt
import com.example.ui.theme.NeonOrange
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalibrationLabScreen(
    settings: OverlaySettings,
    learnedProfile: LearnedCalibrationProfile,
    onGravityChange: (Float) -> Unit,
    onPullBackChange: (Float) -> Unit,
    onThrowPowerChange: (Float) -> Unit,
    onOpacityChange: (Float) -> Unit,
    onStrokeWidthChange: (Float) -> Unit,
    onColorChange: (TrajectoryColorOption) -> Unit,
    onIntervalChange: (Long) -> Unit,
    onDetectionModeChange: (DetectionEngineMode) -> Unit,
    onFreestyleModeChange: (FreestyleTrickMode) -> Unit,
    onShowPullBackChange: (Boolean) -> Unit,
    onShowReticleChange: (Boolean) -> Unit,
    onPreferBankChange: (Boolean) -> Unit,
    onToggleLearningLocked: (Boolean) -> Unit,
    onRemoveRule: (String) -> Unit,
    onResetLearnedProfile: () -> Unit,
    onResetDefaults: () -> Unit,
    onBackToHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBackToHome)

    var previewBall by remember { mutableStateOf(NormalizedPoint(0.24f, 0.72f)) }
    var previewHoop by remember { mutableStateOf(NormalizedPoint(0.75f, 0.36f)) }
    var previewHoopAngle by remember { mutableStateOf(-10f) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 620.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Live interactive trajectory simulator
            Card(
                colors = CardDefaults.cardColors(containerColor = CourtCard),
                border = BorderStroke(1.dp, CyberCyan.copy(alpha = 0.35f)),
                shape = MaterialTheme.shapes.large
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "معاينة حية — اسحب الكرة أو السلة",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "ميل السلة: ${previewHoopAngle.toInt()}°",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyberCyan
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    InteractiveTrajectoryPreview(
                        ball = previewBall,
                        hoop = previewHoop,
                        hoopAngleDeg = previewHoopAngle,
                        settings = settings,
                        learnedProfile = learnedProfile,
                        onMoveBall = { previewBall = it },
                        onMoveHoop = { previewHoop = it }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "زاوية ميل السلة التجريبية",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = previewHoopAngle,
                        onValueChange = { previewHoopAngle = it },
                        valueRange = -30f..30f,
                        colors = SliderDefaults.colors(
                            thumbColor = CyberCyan,
                            activeTrackColor = CyberCyan
                        )
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "جرّب حركات الاستعراض مباشرة:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FreestyleTrickMode.entries.forEach { mode ->
                            val selected = settings.freestyleMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = { onFreestyleModeChange(mode) },
                                label = { Text(mode.shortLabelAr) },
                                modifier = Modifier.testTag("sim_freestyle_chip_${mode.id}"),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = CyberCyan.copy(alpha = 0.22f),
                                    selectedLabelColor = CyberCyan
                                )
                            )
                        }
                    }
                }
            }

            // Physics sliders
            Card(
                colors = CardDefaults.cardColors(containerColor = CourtCard),
                border = BorderStroke(1.dp, CourtOutline),
                shape = MaterialTheme.shapes.large
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "فيزياء القوس والشفافية",
                        style = MaterialTheme.typography.titleLarge
                    )

                    CalibrationSlider(
                        title = "ارتفاع القوس (الجاذبية)",
                        valueLabel = "${String.format("%.2f", settings.gravityScale)}x",
                        value = settings.gravityScale,
                        range = 0.55f..1.85f,
                        accent = NeonOrange,
                        onValueChange = onGravityChange
                    )

                    CalibrationSlider(
                        title = "طول مؤشر السحب الخلفي",
                        valueLabel = "${String.format("%.2f", settings.pullBackMultiplier)}x",
                        value = settings.pullBackMultiplier,
                        range = 0.55f..1.65f,
                        accent = CyberCyan,
                        onValueChange = onPullBackChange
                    )

                    CalibrationSlider(
                        title = "قوة الرمي التلقائي (طول السحبة)",
                        valueLabel = "${String.format("%.2f", settings.throwPowerScale)}x",
                        value = settings.throwPowerScale,
                        range = 0.55f..1.60f,
                        accent = NeonOrange,
                        onValueChange = onThrowPowerChange
                    )

                    CalibrationSlider(
                        title = "شفافية الخط الشفاف",
                        valueLabel = "${(settings.lineOpacity * 100).toInt()}%",
                        value = settings.lineOpacity,
                        range = 0.20f..0.95f,
                        accent = CyberCyan,
                        onValueChange = onOpacityChange
                    )

                    CalibrationSlider(
                        title = "سمك الخط ونقاط التوجيه",
                        valueLabel = "${String.format("%.1f", settings.strokeWidthDp)} dp",
                        value = settings.strokeWidthDp,
                        range = 2.0f..8.0f,
                        accent = NeonOrange,
                        onValueChange = onStrokeWidthChange
                    )
                }
            }

            // Colors & Intervals
            Card(
                colors = CardDefaults.cardColors(containerColor = CourtCard),
                border = BorderStroke(1.dp, CourtOutline),
                shape = MaterialTheme.shapes.large
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "لون المسار ومعدل التحليل",
                        style = MaterialTheme.typography.titleMedium
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        TrajectoryColorOption.entries.forEach { option ->
                            val selected = settings.colorOption == option
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable { onColorChange(option) }
                                    .padding(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(option.composeColor)
                                        .border(
                                            width = if (selected) 3.dp else 1.dp,
                                            color = if (selected) Color.White else CourtOutline,
                                            shape = CircleShape
                                        )
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = option.labelAr,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) option.composeColor else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Text(
                        text = "محرك الذكاء والتعرف على السلة",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val engineLabels = mapOf(
                            DetectionEngineMode.HYBRID to "هجين ذكي",
                            DetectionEngineMode.SHAPE_ONLY to "وحش أوفلاين ⚡",
                            DetectionEngineMode.AI_ONLY to "AI دائماً"
                        )
                        DetectionEngineMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.detectionEngineMode == mode,
                                onClick = { onDetectionModeChange(mode) },
                                label = { Text(engineLabels[mode] ?: mode.labelAr) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("engine_mode_${mode.id}")
                            )
                        }
                    }
                    Text(
                        text = when (settings.detectionEngineMode) {
                            DetectionEngineMode.HYBRID -> "الوضع الحالي: تحليل سريع أوفلاين مع تأكيد بالذكاء الاصطناعي عند الحاجة."
                            DetectionEngineMode.SHAPE_ONLY -> "الوضع الحالي: وحش الأوفلاين ⚡ — سرعة فائقة بدون إنترنت مع تتبع ثبات الكرة."
                            DetectionEngineMode.AI_ONLY -> "الوضع الحالي: تحليل مباشر بالذكاء الاصطناعي في كل مسحة (يحتاج إنترنت)."
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = CyberCyan
                    )

                    Text(
                        text = "سرعة المسح في الوضع التلقائي",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(450L to "سريع 0.45ث", 650L to "متوازن 0.65ث", 1500L to "هادئ 1.5ث").forEach { (ms, label) ->
                            FilterChip(
                                selected = settings.autoScanIntervalMs == ms,
                                onClick = { onIntervalChange(ms) },
                                label = { Text(label) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    ToggleRow(
                        title = "إظهار نقطة السحب الخلفية",
                        checked = settings.showPullBackGuide,
                        onCheckedChange = onShowPullBackChange
                    )

                    ToggleRow(
                        title = "إظهار حلقة الهدف على السلة",
                        checked = settings.showLandingReticle,
                        onCheckedChange = onShowReticleChange
                    )

                    OutlinedButton(
                        onClick = onResetDefaults,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reset_defaults_button"),
                        border = BorderStroke(1.dp, CourtOutline)
                    ) {
                        Icon(Icons.Default.RestartAlt, contentDescription = null)
                        Spacer(modifier = Modifier.size(8.dp))
                        Text("إعادة ضبط الإعدادات الافتراضية")
                    }
                }
            }

            // Persistent Learned Memory Card
            Card(
                colors = CardDefaults.cardColors(containerColor = CourtCard),
                border = BorderStroke(1.dp, CyberCyan.copy(alpha = 0.35f)),
                shape = MaterialTheme.shapes.large
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "ذاكرة التعلّم والتصحيح التلقائي (محفوظة أوفلاين)",
                        style = MaterialTheme.typography.titleMedium,
                        color = CyberCyan
                    )
                    Text(
                        text = "قوس اللعب: ${String.format("%.2f", learnedProfile.learnedArcScale)}x  •  الزوايا الصعبة: ${String.format("%.2f", learnedProfile.hardAngleArcScale)}x\nقوة القريب: ${String.format("%.2f", learnedProfile.nearPowerScale)}x  •  المتوسط: ${String.format("%.2f", learnedProfile.midPowerScale)}x  •  البعيد: ${String.format("%.2f", learnedProfile.farPowerScale)}x",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "رمياتك: ${learnedProfile.humanShotsLearned} (فيديو: ${learnedProfile.videoShotsLearned})  •  ارتداد جدار: ${learnedProfile.bankShotsObserved}  •  أهداف التلقائي: ${learnedProfile.totalAutoScores}  •  تصحيحات: ${learnedProfile.totalAutoCorrections}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MatrixGreen
                    )
                    ToggleRow(
                        title = "تثبيت التعلّم (منع أي تغيير تلقائي 🔒)",
                        checked = learnedProfile.learningLocked,
                        onCheckedChange = onToggleLearningLocked
                    )
                    ToggleRow(
                        title = "تفعيل ارتداد الجدار عند السلة المغلقة 🧱",
                        checked = learnedProfile.preferBankOnBlockedHoop,
                        onCheckedChange = onPreferBankChange
                    )
                    if (learnedProfile.customRules.isNotEmpty()) {
                        Text(
                            text = "قواعد شات التدريب المفعّلة:",
                            style = MaterialTheme.typography.labelMedium,
                            color = CyberCyan
                        )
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
                                    )
                                )
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = onResetLearnedProfile,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reset_learned_memory_button"),
                        border = BorderStroke(1.dp, CyberCyan.copy(alpha = 0.45f))
                    ) {
                        Icon(Icons.Default.RestartAlt, contentDescription = null)
                        Spacer(modifier = Modifier.size(8.dp))
                        Text("تصفير ذاكرة التعلّم والبدء من جديد")
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun InteractiveTrajectoryPreview(
    ball: NormalizedPoint,
    hoop: NormalizedPoint,
    hoopAngleDeg: Float,
    settings: OverlaySettings,
    learnedProfile: LearnedCalibrationProfile,
    onMoveBall: (NormalizedPoint) -> Unit,
    onMoveHoop: (NormalizedPoint) -> Unit
) {
    var draggingBall by remember { mutableStateOf(false) }
    var draggingHoop by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1.45f)
            .clip(MaterialTheme.shapes.medium)
            .background(MidnightCourt)
            .border(1.dp, CourtOutline, MaterialTheme.shapes.medium)
            .pointerInput(ball, hoop) {
                detectDragGestures(
                    onDragStart = { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val dBall = hypot(offset.x - ball.x * w, offset.y - ball.y * h)
                        val dHoop = hypot(offset.x - hoop.x * w, offset.y - hoop.y * h)
                        draggingBall = dBall <= dHoop && dBall < 120f
                        draggingHoop = dHoop < dBall && dHoop < 120f
                    },
                    onDragEnd = {
                        draggingBall = false
                        draggingHoop = false
                    },
                    onDragCancel = {
                        draggingBall = false
                        draggingHoop = false
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val norm = NormalizedPoint(
                            x = (change.position.x / w).coerceIn(0.06f, 0.94f),
                            y = (change.position.y / h).coerceIn(0.10f, 0.90f)
                        )
                        if (draggingBall) onMoveBall(norm)
                        if (draggingHoop) onMoveHoop(norm)
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Subtle court grid
            val gridStep = 32.dp.toPx()
            var gx = gridStep
            while (gx < w) {
                drawLine(CourtCardElevated, Offset(gx, 0f), Offset(gx, h), strokeWidth = 1f)
                gx += gridStep
            }
            var gy = gridStep
            while (gy < h) {
                drawLine(CourtCardElevated, Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
                gy += gridStep
            }

            val solution = TrajectorySolver.solve(
                ball = ball,
                hoop = hoop,
                hoopAngleDeg = hoopAngleDeg,
                settings = settings,
                aspectRatio = w / h,
                sampleCount = 32,
                learnedProfile = learnedProfile
            )

            val arcColor = settings.colorOption.composeColor.copy(alpha = settings.lineOpacity)
            val strokePx = settings.strokeWidthDp.dp.toPx()
            val path = Path().apply {
                solution.points.forEachIndexed { idx, pt ->
                    val x = pt.x * w
                    val y = pt.y * h
                    if (idx == 0) moveTo(x, y) else lineTo(x, y)
                }
            }

            drawPath(
                path = path,
                color = arcColor.copy(alpha = settings.lineOpacity * 0.3f),
                style = Stroke(width = strokePx * 2.8f, cap = StrokeCap.Round)
            )
            drawPath(
                path = path,
                color = arcColor,
                style = Stroke(width = strokePx * 0.7f, cap = StrokeCap.Round)
            )

            for (i in 2 until solution.points.size step 2) {
                val pt = solution.points[i]
                drawCircle(
                    color = arcColor,
                    radius = strokePx * 0.55f,
                    center = Offset(pt.x * w, pt.y * h)
                )
            }

            val ballPos = Offset(ball.x * w, ball.y * h)
            val hoopPos = Offset(hoop.x * w, hoop.y * h)

            if (settings.showPullBackGuide) {
                val pullPos = Offset(solution.pullBackPoint.x * w, solution.pullBackPoint.y * h)
                drawLine(
                    color = arcColor,
                    start = ballPos,
                    end = pullPos,
                    strokeWidth = strokePx * 0.55f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
                )
                drawCircle(
                    color = arcColor,
                    radius = 14.dp.toPx(),
                    center = pullPos,
                    style = Stroke(width = 2.dp.toPx())
                )
            }

            // Basketball handle
            drawCircle(
                color = NeonOrange,
                radius = 15.dp.toPx(),
                center = ballPos
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.75f),
                radius = 18.dp.toPx(),
                center = ballPos,
                style = Stroke(width = 1.5.dp.toPx())
            )

            // Tilted hoop rim
            val rad = Math.toRadians(hoopAngleDeg.toDouble())
            val halfRim = 22.dp.toPx()
            val dx = (cos(rad) * halfRim).toFloat()
            val dy = (sin(rad) * halfRim).toFloat()
            drawLine(
                color = Color.White,
                start = Offset(hoopPos.x - dx, hoopPos.y - dy),
                end = Offset(hoopPos.x + dx, hoopPos.y + dy),
                strokeWidth = 4.dp.toPx(),
                cap = StrokeCap.Round
            )
            if (settings.showLandingReticle) {
                drawCircle(
                    color = arcColor,
                    radius = 18.dp.toPx(),
                    center = hoopPos,
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }
    }
}

@Composable
private fun CalibrationSlider(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    accent: Color,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelSmall,
                color = accent
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent
            )
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
