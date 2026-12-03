package com.example.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.OverlayRuntimeSnapshot
import com.example.physics.OverlaySettings
import kotlin.math.abs

@SuppressLint("ViewConstructor")
class FloatingControlView(
    context: Context,
    private val onScanClick: () -> Unit,
    private val onToggleAutoClick: () -> Unit,
    private val onToggleEditClick: () -> Unit,
    private val onToggleVisibilityClick: () -> Unit,
    private val onCloseClick: () -> Unit,
    private val onDragMoved: (dx: Int, dy: Int) -> Unit
) : LinearLayout(context) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).toInt()

    private val dragHandle: TextView
    private val scanButton: TextView
    private val scanProgress: ProgressBar
    private val autoButton: TextView
    private val editButton: TextView
    private val eyeButton: ImageButton
    private val closeButton: ImageButton

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(8), dp(8), dp(8), dp(8))
        background = GradientDrawable().apply {
            setColor(0xE6151B24.toInt())
            cornerRadius = 22f * density
            setStroke(dp(1), 0x8800E5FF.toInt())
        }

        // Drag handle
        dragHandle = TextView(context).apply {
            text = "⋮⋮"
            textSize = 14f
            setTextColor(0xFF9AA6B8.toInt())
            gravity = Gravity.CENTER
            minimumWidth = dp(48)
            minimumHeight = dp(28)
            contentDescription = "سحب لوحة التحكم"
        }
        setupDragListener(dragHandle)
        addView(dragHandle)

        // Scan AI button
        scanButton = createPillButton("مسح", 0xFFFF6B1A.toInt(), 0xFF1A0900.toInt()).apply {
            contentDescription = "تحليل الشاشة ورسم المسار"
            setOnClickListener { onScanClick() }
        }
        addView(scanButton, marginParams())

        scanProgress = ProgressBar(context).apply {
            visibility = View.GONE
        }
        addView(scanProgress, LayoutParams(dp(26), dp(26)).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        })

        // Auto scan toggle
        autoButton = createPillButton("تلقائي", 0xFF232C3D.toInt(), 0xFFF4F7FB.toInt()).apply {
            contentDescription = "تفعيل التحليل التلقائي"
            setOnClickListener { onToggleAutoClick() }
        }
        addView(autoButton, marginParams())

        // Manual edit toggle
        editButton = createPillButton("تعديل", 0xFF232C3D.toInt(), 0xFFF4F7FB.toInt()).apply {
            contentDescription = "ضبط مكان الكرة والسلة يدوياً"
            setOnClickListener { onToggleEditClick() }
        }
        addView(editButton, marginParams())

        // Toggle line visibility
        eyeButton = ImageButton(context).apply {
            setImageResource(android.R.drawable.ic_menu_view)
            setColorFilter(0xFF00E5FF.toInt())
            background = pillDrawable(0xFF232C3D.toInt())
            minimumWidth = dp(48)
            minimumHeight = dp(42)
            contentDescription = "إظهار أو إخفاء الخط الشفاف"
            setOnClickListener { onToggleVisibilityClick() }
        }
        addView(eyeButton, marginParams())

        // Close overlay
        closeButton = ImageButton(context).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setColorFilter(0xFFFF4D6D.toInt())
            background = pillDrawable(0xFF2D1920.toInt())
            minimumWidth = dp(48)
            minimumHeight = dp(42)
            contentDescription = "إغلاق المساعد العائم"
            setOnClickListener { onCloseClick() }
        }
        addView(closeButton, marginParams())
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
            minimumWidth = dp(54)
            minimumHeight = dp(42)
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
    }

    private fun pillDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = 14f * density
    }

    fun updateState(snapshot: OverlayRuntimeSnapshot, settings: OverlaySettings) {
        if (snapshot.isScanning) {
            scanButton.isEnabled = false
            scanButton.alpha = 0.5f
            scanButton.text = "جاري"
            scanProgress.visibility = View.VISIBLE
        } else if (!snapshot.hasMediaProjection) {
            scanButton.isEnabled = true
            scanButton.alpha = 1f
            scanButton.text = "ربط"
            scanButton.background = pillDrawable(0xFFFFB020.toInt())
            scanButton.setTextColor(0xFF1A0900.toInt())
            scanProgress.visibility = View.GONE
        } else {
            scanButton.isEnabled = true
            scanButton.alpha = 1f
            scanButton.text = "مسح"
            scanButton.background = pillDrawable(0xFFFF6B1A.toInt())
            scanButton.setTextColor(0xFF1A0900.toInt())
            scanProgress.visibility = View.GONE
        }

        if (settings.autoScanEnabled) {
            autoButton.background = pillDrawable(0xFF00E676.toInt())
            autoButton.setTextColor(0xFF002210.toInt())
        } else {
            autoButton.background = pillDrawable(0xFF232C3D.toInt())
            autoButton.setTextColor(0xFFF4F7FB.toInt())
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

        eyeButton.setColorFilter(
            if (snapshot.isLineVisible) 0xFF00E5FF.toInt() else 0xFF6F7D93.toInt()
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragListener(view: View) {
        var lastRawX = 0f
        var lastRawY = 0f
        var dragging = false
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    dragging = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) {
                        val dx = (event.rawX - lastRawX).toInt()
                        val dy = (event.rawY - lastRawY).toInt()
                        if (abs(dx) > 0 || abs(dy) > 0) {
                            onDragMoved(dx, dy)
                            lastRawX = event.rawX
                            lastRawY = event.rawY
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    true
                }
                else -> false
            }
        }
    }
}
