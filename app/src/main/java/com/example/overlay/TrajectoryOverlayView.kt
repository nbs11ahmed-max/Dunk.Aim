package com.example.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import com.example.data.OverlayRuntimeSnapshot
import com.example.physics.NormalizedPoint
import com.example.physics.OverlaySettings
import com.example.physics.TrajectorySolver
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@SuppressLint("ViewConstructor")
class TrajectoryOverlayView(
    context: Context,
    private val onManualPointsChanged: (ball: NormalizedPoint?, hoop: NormalizedPoint?) -> Unit
) : View(context) {

    private var snapshot = OverlayRuntimeSnapshot()
    private var settings = OverlaySettings()

    private val density = resources.displayMetrics.density

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val coreLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val pullLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(12f * density, 10f * density), 0f)
    }

    private val ballRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = 0xFFFF6B1A.toInt()
    }

    private val hoopRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
    }

    private val fillHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xB80E1117.toInt()
    }

    private val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }

    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF4F7FB.toInt()
        textSize = 12f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val labelSmallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 10.5f * density
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val arcPath = Path()
    private val screenLoc = IntArray(2)

    private enum class DragTarget { NONE, BALL, HOOP }
    private var activeDragTarget = DragTarget.NONE

    fun updateState(newSnapshot: OverlayRuntimeSnapshot, newSettings: OverlaySettings) {
        snapshot = newSnapshot
        settings = newSettings
        invalidate()
    }

    private fun resolveFullScreenBounds(): Pair<Float, Float> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val rect = wm.maximumWindowMetrics.bounds
            rect.width().toFloat().coerceAtLeast(1f) to rect.height().toFloat().coerceAtLeast(1f)
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels.toFloat().coerceAtLeast(1f) to dm.heightPixels.toFloat().coerceAtLeast(1f)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!snapshot.isLineVisible) return

        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f) return

        val (screenW, screenH) = resolveFullScreenBounds()
        getLocationOnScreen(screenLoc)
        val offX = screenLoc[0].toFloat()
        val offY = screenLoc[1].toFloat()

        fun toViewX(normX: Float): Float = normX * screenW - offX
        fun toViewY(normY: Float): Float = normY * screenH - offY

        val baseColor = settings.colorOption.argb
        val alpha255 = (settings.lineOpacity.coerceIn(0.2f, 0.95f) * 255).toInt()
        val strokePx = settings.strokeWidthDp * density

        val solution = TrajectorySolver.solve(
            ball = snapshot.ballPoint,
            hoop = snapshot.hoopPoint,
            hoopAngleDeg = snapshot.hoopAngleDeg,
            settings = settings,
            recommendedArcHeight = snapshot.recommendedArcHeight,
            aspectRatio = screenW / screenH,
            sampleCount = 34,
            learnedProfile = snapshot.learnedProfile
        )

        // 1. Build parabolic curve path
        arcPath.reset()
        solution.points.forEachIndexed { index, pt ->
            val px = toViewX(pt.x)
            val py = toViewY(pt.y)
            if (index == 0) arcPath.moveTo(px, py) else arcPath.lineTo(px, py)
        }

        // Soft neon halo + translucent core path
        glowPaint.color = withAlpha(baseColor, (alpha255 * 0.28f).toInt())
        glowPaint.strokeWidth = strokePx * 3.0f
        canvas.drawPath(arcPath, glowPaint)

        coreLinePaint.color = withAlpha(baseColor, (alpha255 * 0.72f).toInt())
        coreLinePaint.strokeWidth = strokePx * 0.75f
        canvas.drawPath(arcPath, coreLinePaint)

        // Luminous aiming dots along the arc
        dotPaint.color = withAlpha(baseColor, alpha255)
        for (i in 2 until solution.points.size step 2) {
            val pt = solution.points[i]
            val radius = (strokePx * 0.65f) * (1f - (i.toFloat() / solution.points.size) * 0.22f)
            canvas.drawCircle(toViewX(pt.x), toViewY(pt.y), radius.coerceAtLeast(2f * density), dotPaint)
        }

        // 2. Pull-back guide line & target ring behind the ball (optional)
        val ballPxX = toViewX(snapshot.ballPoint.x)
        val ballPxY = toViewY(snapshot.ballPoint.y)
        if (settings.showPullBackGuide) {
            val pullX = toViewX(solution.pullBackPoint.x)
            val pullY = toViewY(solution.pullBackPoint.y)

            pullLinePaint.color = withAlpha(baseColor, (alpha255 * 0.65f).toInt())
            pullLinePaint.strokeWidth = strokePx * 0.6f
            canvas.drawLine(ballPxX, ballPxY, pullX, pullY, pullLinePaint)

            fillHintPaint.color = withAlpha(baseColor, (alpha255 * 0.18f).toInt())
            canvas.drawCircle(pullX, pullY, 18f * density, fillHintPaint)

            hoopRingPaint.color = withAlpha(baseColor, alpha255)
            hoopRingPaint.strokeWidth = 2.2f * density
            canvas.drawCircle(pullX, pullY, 18f * density, hoopRingPaint)
            canvas.drawCircle(pullX, pullY, 4.5f * density, dotPaint)
        }

        // 3. Ball origin ring
        val ballRadiusPx = if (snapshot.isManualEditMode) 28f * density else 19f * density
        ballRingPaint.color = withAlpha(0xFFFF6B1A.toInt(), if (snapshot.isManualEditMode) 245 else alpha255)
        canvas.drawCircle(ballPxX, ballPxY, ballRadiusPx, ballRingPaint)
        if (snapshot.isManualEditMode) {
            fillHintPaint.color = 0x44FF6B1A
            canvas.drawCircle(ballPxX, ballPxY, ballRadiusPx, fillHintPaint)
            canvas.drawText("الكرة", ballPxX, ballPxY - ballRadiusPx - 6f * density, labelSmallPaint)
        }

        // 4. Target hoop rim reticle + entry bar
        val hoopPxX = toViewX(snapshot.hoopPoint.x)
        val hoopPxY = toViewY(snapshot.hoopPoint.y)
        if (settings.showLandingReticle || snapshot.isManualEditMode) {
            val hoopRadius = if (snapshot.isManualEditMode) 28f * density else 20f * density
            hoopRingPaint.color = withAlpha(baseColor, if (snapshot.isManualEditMode) 250 else alpha255)
            hoopRingPaint.strokeWidth = 2.6f * density
            canvas.drawCircle(hoopPxX, hoopPxY, hoopRadius, hoopRingPaint)

            // Tilted rim bar indicator matching hoopAngleDeg
            val rad = Math.toRadians(snapshot.hoopAngleDeg.toDouble())
            val barHalf = 24f * density
            val rx = (cos(rad) * barHalf).toFloat()
            val ry = (sin(rad) * barHalf).toFloat()
            canvas.drawLine(hoopPxX - rx, hoopPxY - ry, hoopPxX + rx, hoopPxY + ry, hoopRingPaint)

            // Crosshair center
            canvas.drawCircle(hoopPxX, hoopPxY, 4f * density, dotPaint)

            if (snapshot.isManualEditMode) {
                fillHintPaint.color = withAlpha(baseColor, 65)
                canvas.drawCircle(hoopPxX, hoopPxY, hoopRadius, fillHintPaint)
                canvas.drawText("السلة", hoopPxX, hoopPxY - hoopRadius - 6f * density, labelSmallPaint)
            }
        }

        // 5. Subtle status HUD chip at top-center
        drawStatusChip(canvas, vw, baseColor, solution.launchAngleDeg.toInt())
    }

    private fun drawStatusChip(canvas: Canvas, widthPx: Float, accentColor: Int, angleDeg: Int) {
        val statusText = when {
            snapshot.isScanning -> "جاري تحليل الشاشة بالذكاء الاصطناعي..."
            snapshot.isManualEditMode -> "اسحب دائرة الكرة والسلة ثم اضغط قفل"
            snapshot.lastError != null -> "تعذر التحليل: ${snapshot.lastError}"
            settings.learningModeEnabled -> {
                val learnedCount = snapshot.learnedProfile.humanShotsLearned
                "🎓 يتعلّم من لعبك ($learnedCount رمية) • قوس ${String.format("%.2f", snapshot.learnedProfile.learnedArcScale)}x"
            }
            snapshot.gameDetected -> {
                val confPct = (snapshot.confidence * 100).toInt()
                val speedTxt = snapshot.lastScanDurationMs?.let { " • ${it}ms" } ?: ""
                "زاوية ${angleDeg}° • دقة ${confPct}%$speedTxt"
            }
            else -> snapshot.shotNote
        }

        val textWidth = badgeTextPaint.measureText(statusText)
        val padH = 14f * density
        val padV = 7f * density
        val topMargin = 42f * density
        val chipWidth = (textWidth + padH * 2).coerceAtMost(widthPx * 0.88f)
        val left = (widthPx - chipWidth) / 2f
        val rect = RectF(left, topMargin, left + chipWidth, topMargin + 28f * density + padV)

        badgeBorderPaint.color = if (snapshot.lastError != null) 0xFFFF4D6D.toInt() else withAlpha(accentColor, 180)
        canvas.drawRoundRect(rect, 16f * density, 16f * density, badgeBgPaint)
        canvas.drawRoundRect(rect, 16f * density, 16f * density, badgeBorderPaint)

        val baseline = rect.centerY() - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
        badgeTextPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(statusText, rect.centerX(), baseline, badgeTextPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!snapshot.isManualEditMode) return false
        val (screenW, screenH) = resolveFullScreenBounds()
        getLocationOnScreen(screenLoc)
        val sx = event.x + screenLoc[0].toFloat()
        val sy = event.y + screenLoc[1].toFloat()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val ballDist = hypot(sx - snapshot.ballPoint.x * screenW, sy - snapshot.ballPoint.y * screenH)
                val hoopDist = hypot(sx - snapshot.hoopPoint.x * screenW, sy - snapshot.hoopPoint.y * screenH)
                val hitSlop = 56f * density
                activeDragTarget = when {
                    ballDist <= hitSlop && ballDist <= hoopDist -> DragTarget.BALL
                    hoopDist <= hitSlop -> DragTarget.HOOP
                    else -> DragTarget.NONE
                }
                return activeDragTarget != DragTarget.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                val norm = NormalizedPoint(
                    x = (sx / screenW).coerceIn(0.03f, 0.97f),
                    y = (sy / screenH).coerceIn(0.05f, 0.95f)
                )
                when (activeDragTarget) {
                    DragTarget.BALL -> onManualPointsChanged(norm, null)
                    DragTarget.HOOP -> onManualPointsChanged(null, norm)
                    DragTarget.NONE -> return false
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val handled = activeDragTarget != DragTarget.NONE
                activeDragTarget = DragTarget.NONE
                return handled
            }
        }
        return false
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        val clamped = alpha.coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (clamped shl 24)
    }
}
