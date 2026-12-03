package com.example.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.physics.AimDetectionResult
import com.example.physics.NormalizedPoint
import com.example.physics.OverlaySettings
import com.example.physics.TrajectorySolver
import com.example.ui.ScreenshotAnalysisUiState
import com.example.ui.theme.AlertRose
import com.example.ui.theme.CourtCard
import com.example.ui.theme.CourtOutline
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.MatrixGreen
import com.example.ui.theme.MidnightCourt
import com.example.ui.theme.NeonOrange

@Composable
fun ScreenshotAnalyzerScreen(
    uiState: ScreenshotAnalysisUiState,
    settings: OverlaySettings,
    onImagePicked: (android.net.Uri) -> Unit,
    onApplyToOverlay: (AimDetectionResult, Long) -> Unit,
    onBackToHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBackToHome)

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onImagePicked(uri)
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
            Card(
                colors = CardDefaults.cardColors(containerColor = CourtCard),
                border = BorderStroke(1.dp, CourtOutline),
                shape = MaterialTheme.shapes.large
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "اختبار تحليل لقطات الشاشة (بدون أذونات)",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "جرّب دقة الذكاء الاصطناعي على أي لقطة شاشة من لعبة Dunk Shot لترى الخط الشفاف ونقطة السحب فوراً.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("pick_screenshot_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonOrange,
                            contentColor = Color(0xFF1A0900)
                        ),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("اختيار لقطة شاشة للتحليل", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            when (uiState) {
                is ScreenshotAnalysisUiState.Idle -> {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CourtCard),
                        border = BorderStroke(1.dp, CourtOutline),
                        shape = MaterialTheme.shapes.large
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhotoLibrary,
                                contentDescription = null,
                                tint = CyberCyan,
                                modifier = Modifier.size(44.dp)
                            )
                            Text(
                                text = "اختر صورة من اللعبة لاختبار رسم المسار الشفاف",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "يستخدم منتقي الصور الآمن من أندرويد دون الحاجة لصلاحية الوصول للملفات.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                is ScreenshotAnalysisUiState.Loading -> {
                    ScreenshotCanvasCard(
                        bitmap = uiState.bitmap,
                        detection = null,
                        settings = settings,
                        isLoading = true
                    )
                }

                is ScreenshotAnalysisUiState.Success -> {
                    ScreenshotCanvasCard(
                        bitmap = uiState.bitmap,
                        detection = uiState.detection,
                        settings = settings,
                        isLoading = false
                    )

                    Card(
                        colors = CardDefaults.cardColors(containerColor = CourtCard),
                        border = BorderStroke(
                            1.dp,
                            if (uiState.detection.gameDetected) MatrixGreen.copy(alpha = 0.5f) else NeonOrange
                        ),
                        shape = MaterialTheme.shapes.large
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = if (uiState.detection.gameDetected) MatrixGreen else NeonOrange
                                )
                                Text(
                                    text = if (uiState.detection.gameDetected) {
                                        "تم التعرف على السلة (${(uiState.detection.confidence * 100).toInt()}% • ${uiState.durationMs}ms)"
                                    } else {
                                        "لم يتم رصد لعبة سلة واضحة في الصورة"
                                    },
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }

                            if (uiState.detection.shotNote.isNotBlank()) {
                                Text(
                                    text = uiState.detection.shotNote,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = CyberCyan
                                )
                            }

                            if (uiState.detection.gameDetected) {
                                FilledTonalButton(
                                    onClick = { onApplyToOverlay(uiState.detection, uiState.durationMs) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Send, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("إرسال هذا المسار للطبقة العائمة")
                                }
                            }
                        }
                    }
                }

                is ScreenshotAnalysisUiState.Error -> {
                    if (uiState.bitmap != null) {
                        ScreenshotCanvasCard(
                            bitmap = uiState.bitmap,
                            detection = null,
                            settings = settings,
                            isLoading = false
                        )
                    }
                    Surface(
                        color = AlertRose.copy(alpha = 0.14f),
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, AlertRose.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = uiState.message,
                            color = AlertRose,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ScreenshotCanvasCard(
    bitmap: Bitmap,
    detection: AimDetectionResult?,
    settings: OverlaySettings,
    isLoading: Boolean
) {
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val aspect = remember(bitmap) {
        (bitmap.width.toFloat() / bitmap.height.toFloat().coerceAtLeast(1f)).coerceIn(0.42f, 2.2f)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MidnightCourt),
        border = BorderStroke(1.dp, CourtOutline),
        shape = MaterialTheme.shapes.large
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
                .clip(MaterialTheme.shapes.large),
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = imageBitmap,
                contentDescription = "لقطة الشاشة قيد التحليل",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize()
            )

            if (detection != null && detection.gameDetected) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val ball = NormalizedPoint(detection.ballX, detection.ballY)
                    val hoop = NormalizedPoint(detection.hoopX, detection.hoopY)
                    val solution = TrajectorySolver.solve(
                        ball = ball,
                        hoop = hoop,
                        hoopAngleDeg = detection.hoopAngleDeg,
                        settings = settings,
                        recommendedArcHeight = detection.recommendedArcHeight,
                        aspectRatio = w / h,
                        sampleCount = 34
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
                        color = arcColor.copy(alpha = settings.lineOpacity * 0.35f),
                        style = Stroke(width = strokePx * 3f, cap = StrokeCap.Round)
                    )
                    drawPath(
                        path = path,
                        color = arcColor,
                        style = Stroke(width = strokePx * 0.8f, cap = StrokeCap.Round)
                    )

                    for (i in 2 until solution.points.size step 2) {
                        val pt = solution.points[i]
                        drawCircle(
                            color = arcColor,
                            radius = strokePx * 0.6f,
                            center = Offset(pt.x * w, pt.y * h)
                        )
                    }

                    val ballPos = Offset(ball.x * w, ball.y * h)
                    val hoopPos = Offset(hoop.x * w, hoop.y * h)
                    val pullPos = Offset(solution.pullBackPoint.x * w, solution.pullBackPoint.y * h)

                    if (settings.showPullBackGuide) {
                        drawLine(
                            color = arcColor,
                            start = ballPos,
                            end = pullPos,
                            strokeWidth = strokePx * 0.6f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
                        )
                        drawCircle(
                            color = arcColor,
                            radius = 14.dp.toPx(),
                            center = pullPos,
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }

                    drawCircle(
                        color = NeonOrange,
                        radius = 15.dp.toPx(),
                        center = ballPos,
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                    drawCircle(
                        color = arcColor,
                        radius = 18.dp.toPx(),
                        center = hoopPos,
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                }
            }

            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MidnightCourt.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(color = CyberCyan)
                        Text(
                            text = "الذكاء الاصطناعي يحلل موقع الكرة والسلة...",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}
