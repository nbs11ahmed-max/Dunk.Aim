package com.example.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.example.data.OverlayRuntimeSnapshot
import com.example.physics.FreestyleTrickMode
import com.example.physics.OverlaySettings
import kotlin.math.abs
import kotlin.math.hypot

@SuppressLint("ViewConstructor")
class FloatingControlView(
    context: Context,
    private val onScanClick: () -> Unit,
    private val onToggleAutoClick: () -> Unit,
    private val onThrowClick: () -> Unit,
    private val onThrowLongClick: () -> Unit,
    private val onCycleFreestyleClick: () -> Unit,
    private val onToggleLearnClick: () -> Unit,
    private val onToggleEditClick: () -> Unit,
    private val onToggleCollapseClick: () -> Unit,
    private val onToggleVisibilityClick: () -> Unit,
    private val onCloseClick: () -> Unit,
    private val onDragMoved: (dx: Int, dy: Int) -> Unit
) : LinearLayout(context) {

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private fun dp(v: Int): Int = (v * density).toInt()

    private val expandedContainer: LinearLayout
    private val collapsedEyeButton: ImageButton

    private val dragHandle: TextView
    private val scanButton: TextView
    private val scanProgress: ProgressBar
    private val autoButton: TextView
    private val throwButton: TextView
    private val freestyleButton: TextView
    private val learnButton: TextView
    private val editButton: TextView
    private val collapseButton: ImageButton
    private val lineToggleButton: TextView
    private val closeButton: ImageButton

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER

        // 1. Collapsed circular Eye button (keeps trajectory line visible while hiding menu)
        collapsedEyeButton = ImageButton(context).apply {
            setImageResource(android.R.drawable.ic_menu_view)
            setColorFilter(0xFF00E5FF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xD9151B24.toInt())
                setStroke(dp(2), 0xCC00E5FF.toInt())
            }
            contentDescription = "إظهار القائمة العائمة"
            visibility = View.GONE
        }
        setupDragOrClickListener(collapsedEyeButton, onTap = onToggleCollapseClick)
        addView(collapsedEyeButton, LayoutParams(dp(48), dp(48)))

        // 2. Expanded floating control panel
        expandedContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(6), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(0xE6151B24.toInt())
                cornerRadius = 22f * density
                setStroke(dp(1), 0x8800E5FF.toInt())
            }
        }

        dragHandle = TextView(context).apply {
            text = "⋮⋮"
            textSize = 14f
            setTextColor(0xFF9AA6B8.toInt())
            gravity = Gravity.CENTER
            minimumWidth = dp(52)
            minimumHeight = dp(26)
            contentDescription = "سحب لوحة التحكم"
        }
        setupDragOrClickListener(dragHandle, onTap = null)
        expandedContainer.addView(dragHandle)

        // Scan / Reconnect button (Cool Electric Blue — never orange so it won't mimic the basketball)
        scanButton = createPillButton("مسح", 0xFF1E88E5.toInt(), 0xFFFFFFFF.toInt()).apply {
            contentDescription = "تحليل الشاشة ورسم المسار"
            setOnClickListener { onScanClick() }
        }
        expandedContainer.addView(scanButton, marginParams())

        scanProgress = ProgressBar(context).apply {
            visibility = View.GONE
        }
        expandedContainer.addView(scanProgress, LayoutParams(dp(24), dp(24)).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        })

        // Auto-scan toggle
        autoButton = createPillButton("تلقائي", 0xFF232C3D.toInt(), 0xFFF4F7FB.toInt()).apply {
            contentDescription = "تفعيل التحليل التلقائي"
            setOnClickListener { onToggleAutoClick() }
        }
        expandedContainer.addView(autoButton, marginParams())

        // Auto-throw button (tap = single throw, long-press = toggle Beast Auto-Throw!)
        throwButton = createPillButton("رمي", 0xFF073642.toInt(), 0xFF00E5FF.toInt()).apply {
            contentDescription = "ضغطة للرمي، ضغطة مطولة لتفعيل أو إيقاف الرمي التلقائي المستمر"
            setOnClickListener { onThrowClick() }
            setOnLongClickListener { view ->
                view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                onThrowLongClick()
                true
            }
        }
        expandedContainer.addView(throwButton, marginParams())

        // Freestyle trick-shot cycler (Off -> Double-Wall -> Single-Wall -> Sky Moon -> Random)
        freestyleButton = createPillButton("عادي 🎯", 0xFF232C3D.toInt(), 0xFF80DEEA.toInt()).apply {
            contentDescription = "تبديل وضع الاستعراض والفريستايل (جدارين، جدار، رمية السماء، عشوائي)"
            setOnClickListener { onCycleFreestyleClick() }
        }
        expandedContainer.addView(freestyleButton, marginParams())

        // Offline Human-Play Learning toggle ("يتعلم من لعبي")
        learnButton = createPillButton("تعلّم", 0xFF232C3D.toInt(), 0xFFD1C4E9.toInt()).apply {
            contentDescription = "تفعيل وضع التعلّم من لعبك أوفلاين"
            setOnClickListener { onToggleLearnClick() }
        }
        expandedContainer.addView(learnButton, marginParams())

        // Manual edit toggle
        editButton = createPillButton("تعديل", 0xFF232C3D.toInt(), 0xFFF4F7FB.toInt()).apply {
            contentDescription = "ضبط مكان الكرة والسلة يدوياً"
            setOnClickListener { onToggleEditClick() }
        }
        expandedContainer.addView(editButton, marginParams())

        // Collapse menu into Eye Circle (keeps line visible!)
        collapseButton = ImageButton(context).apply {
            setImageResource(android.R.drawable.ic_menu_view)
            setColorFilter(0xFF00E5FF.toInt())
            background = pillDrawable(0xFF232C3D.toInt())
            minimumWidth = dp(52)
            minimumHeight = dp(40)
            contentDescription = "تصغير القائمة لدائرة عين مع بقاء الخط"
            setOnClickListener { onToggleCollapseClick() }
        }
        expandedContainer.addView(collapseButton, marginParams())

        // Toggle line visibility itself
        lineToggleButton = createPillButton("الخط", 0xFF232C3D.toInt(), 0xFFA7B3C6.toInt()).apply {
            contentDescription = "إظهار أو إخفاء الخط الشفاف"
            setOnClickListener { onToggleVisibilityClick() }
        }
        expandedContainer.addView(lineToggleButton, marginParams())

        // Close overlay (Cool neutral slate so no red/orange pixels appear on floating menu)
        closeButton = ImageButton(context).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setColorFilter(0xFFB0BEC5.toInt())
            background = pillDrawable(0xFF1F2633.toInt())
            minimumWidth = dp(52)
            minimumHeight = dp(40)
            contentDescription = "إغلاق المساعد العائم"
            setOnClickListener { onCloseClick() }
        }
        expandedContainer.addView(closeButton, marginParams())

        addView(expandedContainer)
    }

    private fun marginParams(): LayoutParams = LayoutParams(
        LayoutParams.MATCH_PARENT,
        LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = dp(5)
    }

    private fun createPillButton(label: String, bgColor: Int, textColor: Int): TextView {
        return TextView(context).apply {
            text = label
            textSize = 11.5f
            setTextColor(textColor)
            gravity = Gravity.CENTER
            background = pillDrawable(bgColor)
            minimumWidth = dp(56)
            minimumHeight = dp(38)
            setPadding(dp(8), dp(5), dp(8), dp(5))
        }
    }

    private fun pillDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = 14f * density
    }

    fun updateState(snapshot: OverlayRuntimeSnapshot, settings: OverlaySettings) {
        val isBeastContinuous = settings.autoThrowEnabled && settings.autoScanEnabled
        if (snapshot.isMenuCollapsed) {
            expandedContainer.visibility = View.GONE
            collapsedEyeButton.visibility = View.VISIBLE
            collapsedEyeButton.setColorFilter(if (isBeastContinuous) 0xFF00E676.toInt() else 0xFF00E5FF.toInt())
            collapsedEyeButton.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xD9151B24.toInt())
                setStroke(dp(2), if (isBeastContinuous) 0xCC00E676.toInt() else 0xCC00E5FF.toInt())
            }
            return
        } else {
            collapsedEyeButton.visibility = View.GONE
            expandedContainer.visibility = View.VISIBLE
        }

        if (snapshot.isScanning) {
            scanButton.isEnabled = false
            scanButton.alpha = 0.5f
            scanButton.text = "جاري"
            scanProgress.visibility = View.VISIBLE
        } else if (!snapshot.hasMediaProjection) {
            scanButton.isEnabled = true
            scanButton.alpha = 1f
            scanButton.text = "ربط"
            scanButton.background = pillDrawable(0xFF5E35B1.toInt())
            scanButton.setTextColor(0xFFFFFFFF.toInt())
            scanProgress.visibility = View.GONE
        } else {
            scanButton.isEnabled = true
            scanButton.alpha = 1f
            scanButton.text = "مسح"
            scanButton.background = pillDrawable(0xFF1E88E5.toInt())
            scanButton.setTextColor(0xFFFFFFFF.toInt())
            scanProgress.visibility = View.GONE
        }

        if (settings.autoScanEnabled) {
            autoButton.text = if (isBeastContinuous || settings.autoScanMaxCount == 0) {
                "تلقائي ∞"
            } else {
                "تلقائي ${snapshot.currentAutoRunPasses}/${settings.autoScanMaxCount}"
            }
            autoButton.background = pillDrawable(0xFF00E676.toInt())
            autoButton.setTextColor(0xFF002210.toInt())
        } else {
            autoButton.text = if (snapshot.isAutoLocked) "مقفل ✓" else "تلقائي"
            autoButton.background = pillDrawable(0xFF232C3D.toInt())
            autoButton.setTextColor(if (snapshot.isAutoLocked) 0xFF00E676.toInt() else 0xFFF4F7FB.toInt())
        }

        val throwReady = AutoThrowAccessibilityService.isAvailable()
        if (snapshot.isThrowInProgress) {
            throwButton.isEnabled = false
            throwButton.text = "يرمي..."
            throwButton.background = pillDrawable(0xFF0288D1.toInt())
            throwButton.setTextColor(0xFFFFFFFF.toInt())
        } else if (isBeastContinuous && throwReady) {
            throwButton.isEnabled = true
            throwButton.text = "تلقائي ⚡"
            throwButton.background = pillDrawable(0xFF00E676.toInt())
            throwButton.setTextColor(0xFF002210.toInt())
        } else if (throwReady && snapshot.gameDetected) {
            throwButton.isEnabled = true
            throwButton.text = "رمي"
            throwButton.background = pillDrawable(0xFF00E5FF.toInt())
            throwButton.setTextColor(0xFF002026.toInt())
        } else {
            throwButton.isEnabled = true
            throwButton.text = if (throwReady) "رمي" else "تفعيل رمي"
            throwButton.background = pillDrawable(0xFF1E2B38.toInt())
            throwButton.setTextColor(0xFF00E5FF.toInt())
        }

        freestyleButton.text = settings.freestyleMode.shortLabelAr
        when (settings.freestyleMode) {
            FreestyleTrickMode.OFF -> {
                freestyleButton.background = pillDrawable(0xFF232C3D.toInt())
                freestyleButton.setTextColor(0xFF9AA6B8.toInt())
            }
            FreestyleTrickMode.DOUBLE_WALL -> {
                freestyleButton.background = pillDrawable(0xFF006064.toInt())
                freestyleButton.setTextColor(0xFF00E5FF.toInt())
            }
            FreestyleTrickMode.SINGLE_WALL -> {
                freestyleButton.background = pillDrawable(0xFF283593.toInt())
                freestyleButton.setTextColor(0xFFC5CAE9.toInt())
            }
            FreestyleTrickMode.SKY_MOON -> {
                freestyleButton.background = pillDrawable(0xFF4A148C.toInt())
                freestyleButton.setTextColor(0xFFE1BEE7.toInt())
            }
            FreestyleTrickMode.RANDOM_SHOW -> {
                freestyleButton.background = pillDrawable(0xFF004D40.toInt())
                freestyleButton.setTextColor(0xFF69F0AE.toInt())
            }
        }

        if (snapshot.learnedProfile.learningLocked) {
            learnButton.text = "مثبّت 🔒"
            learnButton.background = pillDrawable(0xFF2D2512.toInt())
            learnButton.setTextColor(0xFFFFD54F.toInt())
        } else if (settings.learningModeEnabled) {
            learnButton.text = "يتعلّم 🎓"
            learnButton.background = pillDrawable(0xFF6A1B9A.toInt())
            learnButton.setTextColor(0xFFFFFFFF.toInt())
        } else {
            learnButton.text = "تعلّم"
            learnButton.background = pillDrawable(0xFF232C3D.toInt())
            learnButton.setTextColor(0xFFD1C4E9.toInt())
        }

        if (snapshot.isManualEditMode) {
            editButton.text = "قفل"
            editButton.background = pillDrawable(0xFF00E5FF.toInt())
            editButton.setTextColor(0xFF002026.toInt())
        } else {
            editButton.text = "تعديل"
            editButton.background = pillDrawable(0xFF232C3D.toInt())
            editButton.setTextColor(0xFFF4F7FB.toInt())
        }

        if (snapshot.isLineVisible) {
            lineToggleButton.text = "الخط ✓"
            lineToggleButton.background = pillDrawable(0xFF232C3D.toInt())
            lineToggleButton.setTextColor(0xFF00E5FF.toInt())
        } else {
            lineToggleButton.text = "مخفي"
            lineToggleButton.background = pillDrawable(0xFF1A1E26.toInt())
            lineToggleButton.setTextColor(0xFF6F7D93.toInt())
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragOrClickListener(view: View, onTap: (() -> Unit)?) {
        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val totalDist = hypot(event.rawX - downRawX, event.rawY - downRawY)
                    if (totalDist > touchSlop) {
                        moved = true
                    }
                    val dx = (event.rawX - lastRawX).toInt()
                    val dy = (event.rawY - lastRawY).toInt()
                    if (moved && (abs(dx) > 0 || abs(dy) > 0)) {
                        onDragMoved(dx, dy)
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved && onTap != null) {
                        onTap()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
    }
}
