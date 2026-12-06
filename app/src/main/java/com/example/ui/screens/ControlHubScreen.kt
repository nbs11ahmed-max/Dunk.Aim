package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.LinearProgressIndicator
import com.example.R
import com.example.data.OverlayRuntimeSnapshot
import com.example.physics.DetectionEngineMode
import com.example.physics.FreestyleTrickMode
import com.example.physics.LearnedCalibrationProfile
import com.example.physics.OverlaySettings
import com.example.ui.VideoLearningUiState
import com.example.ui.theme.AlertRose
import com.example.ui.theme.CourtCard
import com.example.ui.theme.CourtCardElevated
import com.example.ui.theme.CourtOutline
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.MatrixGreen
import com.example.ui.theme.MidnightCourt
import com.example.ui.theme.NeonOrange
import com.example.ui.theme.WarmAmber

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlHubScreen(
    hasOverlayPermission: Boolean,
    hasNotificationPermission: Boolean,
    needsNotificationPermission: Boolean,
    isAutoThrowReady: Boolean,
    runtimeState: OverlayRuntimeSnapshot,
    settings: OverlaySettings,
    learnedProfile: LearnedCalibrationProfile,
    videoLearningState: VideoLearningUiState,
    onRequestOverlayPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onStartOverlay: () -> Unit,
    onStopOverlay: () -> Unit,
    onTriggerQuickScan: () -> Unit,
    onToggleAutoScan: (Boolean) -> Unit,
    onAutoScanMaxCountChange: (Int) -> Unit,
    onToggleAutoThrow: (Boolean) -> Unit,
    onToggleLearningMode: (Boolean) -> Unit,
    onToggleLearningLocked: (Boolean) -> Unit,
    onVideoPickedForLearning: (Uri) -> Unit,
    onToggleOfflineBeast: (Boolean) -> Unit,
    onFreestyleModeChange: (FreestyleTrickMode) -> Unit,
    onOpenCoachChat: () -> Unit,
    modifier: Modifier = Modifier
) {
    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onVideoPickedForLearning(uri)
        }
    }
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
            HeroStatusBanner(runtimeState = runtimeState)

            // Primary Launch / Stop Controls
            Card(
                colors = CardDefaults.cardColors(containerColor = CourtCard),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (runtimeState.isOverlayRunning) MatrixGreen.copy(alpha = 0.55f) else CourtOutline
                ),
                shape = MaterialTheme.shapes.large
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(
                                    if (runtimeState.isOverlayRunning) MatrixGreen else NeonOrange
                                )
                        )
                        Text(
                            text = if (runtimeState.isOverlayRunning) {
                                stringResource(R.string.status_overlay_active)
                            } else {
                                stringResource(R.string.status_overlay_idle)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    if (!runtimeState.isOverlayRunning) {
                        Button(
                            onClick = onStartOverlay,
                            enabled = hasOverlayPermission,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("start_overlay_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NeonOrange,
                                contentColor = Color(0xFF1A0900)
                            ),
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.btn_start_overlay),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }

                        if (!hasOverlayPermission) {
                            Text(
                                text = "فعّل صلاحية الظهور فوق التطبيقات بالأسفل لتفعيل زر التشغيل.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = NeonOrange
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onTriggerQuickScan,
                                enabled = !runtimeState.isScanning && runtimeState.hasMediaProjection,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .testTag("quick_scan_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CyberCyan,
                                    contentColor = Color(0xFF002026)
                                ),
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Icon(Icons.Default.Radar, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (runtimeState.isScanning) "جاري المسح..." else "مسح الآن",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }

                            OutlinedButton(
                                onClick = onStopOverlay,
                                modifier = Modifier
                                    .height(50.dp)
                                    .testTag("stop_overlay_button"),
                                border = BorderStroke(1.dp, AlertRose.copy(alpha = 0.7f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = AlertRose),
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("إيقاف", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }

                    // Auto-scan + Pass Count Lock Card
                    Surface(
                        color = CourtCardElevated,
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = CyberCyan
                                    )
                                    Column {
                                        Text(
                                            text = "التعرف التلقائي الذكي",
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        Text(
                                            text = if (settings.autoScanMaxCount > 0) {
                                                "يحدد الهدف بدقة ثم يقفل بعد ${settings.autoScanMaxCount} مسحات"
                                            } else {
                                                "يحدث الخط الشفاف تلقائياً باستمرار كل ${(settings.autoScanIntervalMs / 1000f)} ثانية"
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Switch(
                                    checked = settings.autoScanEnabled,
                                    onCheckedChange = onToggleAutoScan,
                                    modifier = Modifier.testTag("auto_scan_switch"),
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color(0xFF002210),
                                        checkedTrackColor = MatrixGreen
                                    )
                                )
                            }

                            Text(
                                text = "عدد مرات التحديث التلقائي قبل التثبيت:",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                listOf(
                                    1 to "1 مرة",
                                    2 to "2 مرتين",
                                    3 to "3 مرات",
                                    5 to "5 مرات",
                                    0 to "مستمر ∞"
                                ).forEach { (count, label) ->
                                    FilterChip(
                                        selected = settings.autoScanMaxCount == count,
                                        onClick = { onAutoScanMaxCountChange(count) },
                                        label = { Text(label) },
                                        modifier = Modifier.testTag("scan_limit_chip_$count"),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = CyberCyan.copy(alpha = 0.22f),
                                            selectedLabelColor = CyberCyan
                                        )
                                    )
                                }
                            }
                        }
                    }

                    // Auto-throw toggle row
                    Surface(
                        color = CourtCardElevated,
                        shape = MaterialTheme.shapes.medium,
                        border = if (settings.autoThrowEnabled) {
                            BorderStroke(1.dp, NeonOrange.copy(alpha = 0.55f))
                        } else {
                            null
                        }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.TouchApp,
                                        contentDescription = null,
                                        tint = NeonOrange
                                    )
                                    Column {
                                        Text(
                                            text = "الرمي التلقائي للكرة",
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        Text(
                                            text = "يرمي الكرة بنفسه على امتداد الخط فور تثبيت الهدف",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Switch(
                                    checked = settings.autoThrowEnabled,
                                    onCheckedChange = onToggleAutoThrow,
                                    modifier = Modifier.testTag("auto_throw_switch"),
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color(0xFF1A0900),
                                        checkedTrackColor = NeonOrange
                                    )
                                )
                            }

                            if (settings.autoThrowEnabled && !isAutoThrowReady) {
                                Text(
                                    text = "فعّل (خدمة الرمي التلقائي) من قائمة الأذونات بالأسفل ليتمكن التطبيق من لمس الشاشة.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NeonOrange
                                )
                            }
                        }
                    }

                    // Offline Beast Mode toggle row
                    val isOfflineBeast = settings.detectionEngineMode == DetectionEngineMode.SHAPE_ONLY
                    Surface(
                        color = CourtCardElevated,
                        shape = MaterialTheme.shapes.medium,
                        border = if (isOfflineBeast) {
                            BorderStroke(1.dp, MatrixGreen.copy(alpha = 0.55f))
                        } else {
                            null
                        }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Bolt,
                                    contentDescription = null,
                                    tint = MatrixGreen
                                )
                                Column {
                                    Text(
                                        text = "وحش الأوفلاين (بدون إنترنت ⚡)",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = "تعرف هندسي فوري فائق الدقة + تتبع السلات المتحركة بدون نت نهائياً",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = isOfflineBeast,
                                onCheckedChange = onToggleOfflineBeast,
                                modifier = Modifier.testTag("offline_beast_switch"),
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color(0xFF002210),
                                    checkedTrackColor = MatrixGreen
                                )
                            )
                        }
                    }

                    // Freestyle & Showoff Trick-Shot Card 🔥
                    val isFreestyleActive = settings.freestyleMode != FreestyleTrickMode.OFF
                    Surface(
                        color = CourtCardElevated,
                        shape = MaterialTheme.shapes.medium,
                        border = if (isFreestyleActive) {
                            BorderStroke(1.dp, CyberCyan.copy(alpha = 0.65f))
                        } else {
                            null
                        }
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
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = if (isFreestyleActive) CyberCyan else NeonOrange
                                )
                                Column {
                                    Text(
                                        text = "وضع الاستعراض والفريستايل 🔥",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = when (settings.freestyleMode) {
                                            FreestyleTrickMode.OFF ->
                                                "مغلق: رمي مباشر بأعلى دقة ممكنة للسكور الطويل."
                                            FreestyleTrickMode.DOUBLE_WALL ->
                                                "ضربة جدارين أسطورية: تصقع بالجدار الأول وترتد عبر الملعب للجدار الثاني ثم تنط فوق السلة وتدخل! ⚡"
                                            FreestyleTrickMode.SINGLE_WALL ->
                                                "ضربة جدار جانبي قوية: تضرب الجدار الجانبي وترتد مباشرة داخل السلة 🧱"
                                            FreestyleTrickMode.SKY_MOON ->
                                                "رمية السماء العالية: قوس عملاق يصل لقمة الشاشة ويهبط عمودياً في قلب السلة 🌙"
                                            FreestyleTrickMode.RANDOM_SHOW ->
                                                "تشكيلة عشوائية ممتعة: تغيّر الحركة بين جدارين، جدار واحد، ورمية السماء مع كل سلة 🎲"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isFreestyleActive) CyberCyan else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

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
                                        modifier = Modifier.testTag("freestyle_chip_${mode.id}"),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = if (mode == FreestyleTrickMode.OFF) {
                                                NeonOrange.copy(alpha = 0.2f)
                                            } else {
                                                CyberCyan.copy(alpha = 0.22f)
                                            },
                                            selectedLabelColor = if (mode == FreestyleTrickMode.OFF) {
                                                NeonOrange
                                            } else {
                                                CyberCyan
                                            }
                                        )
                                    )
                                }
                            }
                        }
                    }

                    // Offline Human-Play Learning + Freeze Lock card
                    Surface(
                        color = CourtCardElevated,
                        shape = MaterialTheme.shapes.medium,
                        border = when {
                            learnedProfile.learningLocked -> BorderStroke(1.dp, WarmAmber.copy(alpha = 0.65f))
                            settings.learningModeEnabled -> BorderStroke(1.dp, CyberCyan.copy(alpha = 0.65f))
                            else -> null
                        }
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
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.School,
                                        contentDescription = null,
                                        tint = if (learnedProfile.learningLocked) MaterialTheme.colorScheme.onSurfaceVariant else CyberCyan
                                    )
                                    Column {
                                        Text(
                                            text = "التعلّم من لعبي (أوفلاين + أونلاين 🎓)",
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        Text(
                                            text = if (learnedProfile.learningLocked) {
                                                "التعلّم التلقائي متوقف لأنك ثبّت إعداداتك المحفوظة 🔒"
                                            } else {
                                                "العب بطريقتك أوفلاين أو أونلاين وسيحلل التطبيق قوسك وسرعة رميك ليقلد أسلوبك بدقة"
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Switch(
                                    checked = settings.learningModeEnabled && !learnedProfile.learningLocked,
                                    enabled = !learnedProfile.learningLocked,
                                    onCheckedChange = onToggleLearningMode,
                                    modifier = Modifier.testTag("learning_mode_switch"),
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color(0xFF002026),
                                        checkedTrackColor = CyberCyan
                                    )
                                )
                            }

                            // Lock / Freeze Learning Switch
                            Surface(
                                color = MidnightCourt.copy(alpha = 0.55f),
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(
                                    1.dp,
                                    if (learnedProfile.learningLocked) WarmAmber.copy(alpha = 0.65f) else CourtOutline
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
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
                                            tint = if (learnedProfile.learningLocked) WarmAmber else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Column {
                                            Text(
                                                text = "تثبيت التعلّم (إيقاف التعديل التلقائي 🔒)",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = if (learnedProfile.learningLocked) WarmAmber else MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = if (learnedProfile.learningLocked) {
                                                    "محمي: لن يتغير القوس أو القوة أثناء اللعب أو الأخطاء"
                                                } else {
                                                    "فعّله بعد الوصول لأفضل وزنية لحمايتها من أي زيادة أو نقص"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Switch(
                                        checked = learnedProfile.learningLocked,
                                        onCheckedChange = onToggleLearningLocked,
                                        modifier = Modifier.testTag("learning_lock_switch"),
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color(0xFF1F1400),
                                            checkedTrackColor = WarmAmber
                                        )
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                MemoryStatBadge(
                                    label = "رمياتك المتعلَّمة",
                                    value = "${learnedProfile.humanShotsLearned}",
                                    accent = CyberCyan,
                                    modifier = Modifier.weight(1f)
                                )
                                MemoryStatBadge(
                                    label = "أهداف تلقائية",
                                    value = "${learnedProfile.totalAutoScores}",
                                    accent = MatrixGreen,
                                    modifier = Modifier.weight(1f)
                                )
                                MemoryStatBadge(
                                    label = "قواعد الشات 💬",
                                    value = "${learnedProfile.customRules.size}",
                                    accent = NeonOrange,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            FilledTonalButton(
                                onClick = {
                                    videoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                    )
                                },
                                enabled = !learnedProfile.learningLocked && videoLearningState !is VideoLearningUiState.Analyzing,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("upload_learning_video_button"),
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Icon(Icons.Default.VideoFile, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = when {
                                        learnedProfile.learningLocked -> "التعلّم مثبّت 🔒 (فك التثبيت لرفع فيديو)"
                                        videoLearningState is VideoLearningUiState.Analyzing -> "جاري تحليل الفيديو واستخراج أسلوبك..."
                                        else -> "رفع فيديو لعب للتعلّم الدقيق 🎬"
                                    },
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }

                            OutlinedButton(
                                onClick = onOpenCoachChat,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("open_coach_chat_button"),
                                border = BorderStroke(1.dp, CyberCyan.copy(alpha = 0.55f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = CyberCyan),
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Icon(Icons.Default.Forum, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "شات التدريب وتوجيه الذكاء مباشرة 💬",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }

                            when (videoLearningState) {
                                is VideoLearningUiState.Analyzing -> {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        LinearProgressIndicator(
                                            progress = { videoLearningState.progress.coerceIn(0f, 1f) },
                                            color = CyberCyan,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Text(
                                            text = "${videoLearningState.stageLabel} (${(videoLearningState.progress * 100).toInt()}%)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CyberCyan
                                        )
                                    }
                                }
                                is VideoLearningUiState.Success -> {
                                    val res = videoLearningState.result
                                    Surface(
                                        color = MatrixGreen.copy(alpha = 0.12f),
                                        shape = MaterialTheme.shapes.small,
                                        border = BorderStroke(1.dp, MatrixGreen.copy(alpha = 0.45f))
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = "تم ترقية التصويب من الفيديو (${res.shotsExtracted} رمية • ${res.framesAnalyzed} إطار)",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MatrixGreen,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = res.summaryAr,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "القوس: ${String.format("%.2f", res.updatedProfile.learnedArcScale)}x  •  الزوايا الصعبة: ${String.format("%.2f", res.updatedProfile.hardAngleArcScale)}x  •  جدار الحصار: ${if (res.updatedProfile.preferBankOnBlockedHoop) "مفعّل 🧱" else "قوس عالٍ"}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = CyberCyan
                                            )
                                        }
                                    }
                                }
                                is VideoLearningUiState.Error -> {
                                    Surface(
                                        color = AlertRose.copy(alpha = 0.12f),
                                        shape = MaterialTheme.shapes.small,
                                        border = BorderStroke(1.dp, AlertRose.copy(alpha = 0.4f))
                                    ) {
                                        Text(
                                            text = videoLearningState.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = AlertRose,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(10.dp)
                                        )
                                    }
                                }
                                VideoLearningUiState.Idle -> {
                                    if (learnedProfile.lastVideoSummaryAr.isNotBlank()) {
                                        Text(
                                            text = "آخر فيديو: ${learnedProfile.lastVideoSummaryAr}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CyberCyan
                                        )
                                    }
                                }
                            }
                        }
                    }

                    AnimatedVisibility(visible = runtimeState.lastError != null) {
                        Surface(
                            color = AlertRose.copy(alpha = 0.14f),
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, AlertRose.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = runtimeState.lastError.orEmpty(),
                                color = AlertRose,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp)
                            )
                        }
                    }
                }
            }

            // Permissions Checklist
            Text(
                text = "الأذونات المطلوبة للتشغيل فوق اللعبة",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(top = 4.dp)
            )

            PermissionTile(
                icon = Icons.Default.Layers,
                title = stringResource(R.string.perm_overlay_title),
                description = stringResource(R.string.perm_overlay_desc),
                granted = hasOverlayPermission,
                testTag = "grant_overlay_button",
                onGrantClick = onRequestOverlayPermission
            )

            if (needsNotificationPermission) {
                PermissionTile(
                    icon = Icons.Default.Notifications,
                    title = stringResource(R.string.perm_notif_title),
                    description = stringResource(R.string.perm_notif_desc),
                    granted = hasNotificationPermission,
                    testTag = "grant_notif_button",
                    onGrantClick = onRequestNotificationPermission
                )
            }

            PermissionTile(
                icon = Icons.Outlined.TouchApp,
                title = "الرمي التلقائي (إمكانية الوصول)",
                description = "اختياري: يسمح للتطبيق بسحب وإفلات الكرة عنك. في Android 13+ إذا كان مقفلاً: معلومات التطبيق (⋮) ← السماح بالإعدادات المقيدة.",
                granted = isAutoThrowReady,
                testTag = "grant_accessibility_button",
                onGrantClick = onOpenAccessibilitySettings
            )

            // Usage steps card
            Card(
                colors = CardDefaults.cardColors(containerColor = CourtCard),
                border = BorderStroke(1.dp, CourtOutline),
                shape = MaterialTheme.shapes.large
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            tint = CyberCyan
                        )
                        Text(
                            text = "طريقة الاستخدام داخل Dunk Shot",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    StepLine("1", "فعّل صلاحية الظهور فوق التطبيقات (وإمكانية الوصول للرمي التلقائي)، ثم اضغط تشغيل واختر (الشاشة بالكامل / Entire screen).")
                    StepLine("2", "افتح Dunk Shot — استخدم زر (تصغير) لإخفاء القائمة وتحويلها لدائرة عين صغيرة بينما يبقى الخط الشفاف ظاهراً، واضغط العين لإعادتها.")
                    StepLine("3", "حدد عدد مرات التحديث (1 أو 2 مثلاً) ليتوقف التلقائي ويثبت بأعلى دقة دون تشويش، أو اضغط (مسح) يدوياً في أي وقت.")
                    StepLine("4", "ضغطة واحدة على (رمي) ترمي الكرة فوراً، و(التعليق / الضغط المطوّل) على زر (رمي) يحوّله لرمي تلقائي مستمر ⚡ والتعليق مرة ثانية يعيده للوضع الطبيعي.")
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun HeroStatusBanner(runtimeState: OverlayRuntimeSnapshot) {
    Card(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, CyberCyan.copy(alpha = 0.3f)),
        colors = CardDefaults.cardColors(containerColor = CourtCard)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(172.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_hero_court_1796305305317),
                contentDescription = stringResource(R.string.hero_banner_desc),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                MidnightCourt.copy(alpha = 0.25f),
                                MidnightCourt.copy(alpha = 0.88f)
                            )
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = MidnightCourt.copy(alpha = 0.8f),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, CyberCyan.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "VISION HUD • GEMINI AI",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyberCyan,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }

                    if (runtimeState.scanCount > 0) {
                        Surface(
                            color = MidnightCourt.copy(alpha = 0.8f),
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = "${runtimeState.scanCount} مسحة",
                                style = MaterialTheme.typography.labelSmall,
                                color = MatrixGreen,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = runtimeState.shotNote,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFD5DFEE)
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionTile(
    icon: ImageVector,
    title: String,
    description: String,
    granted: Boolean,
    testTag: String,
    onGrantClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CourtCard),
        border = BorderStroke(
            1.dp,
            if (granted) MatrixGreen.copy(alpha = 0.45f) else CourtOutline
        ),
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                color = if (granted) MatrixGreen.copy(alpha = 0.16f) else NeonOrange.copy(alpha = 0.16f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (granted) Icons.Default.CheckCircle else icon,
                        contentDescription = null,
                        tint = if (granted) MatrixGreen else NeonOrange
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (granted) {
                Surface(
                    color = MatrixGreen.copy(alpha = 0.15f),
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = stringResource(R.string.btn_granted),
                        style = MaterialTheme.typography.labelMedium,
                        color = MatrixGreen,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            } else {
                FilledTonalButton(
                    onClick = onGrantClick,
                    modifier = Modifier.testTag(testTag)
                ) {
                    Text(stringResource(R.string.btn_grant))
                }
            }
        }
    }
}

@Composable
private fun StepLine(num: String, text: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            color = NeonOrange.copy(alpha = 0.2f),
            shape = CircleShape,
            modifier = Modifier.size(24.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = num,
                    style = MaterialTheme.typography.labelSmall,
                    color = NeonOrange,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MemoryStatBadge(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MidnightCourt.copy(alpha = 0.72f),
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = accent,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
