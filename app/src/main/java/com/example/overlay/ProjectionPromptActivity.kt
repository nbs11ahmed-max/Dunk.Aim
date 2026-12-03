package com.example.overlay

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.example.data.OverlayRuntimeState

/**
 * Transparent trampoline Activity launched from the floating overlay pill whenever
 * MediaProjection needs to be re-authorized directly on top of the active game.
 */
class ProjectionPromptActivity : ComponentActivity() {

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            OverlayGuideService.attachProjection(
                context = this,
                resultCode = result.resultCode,
                data = data,
                triggerScanImmediately = true
            )
        } else {
            OverlayRuntimeState.setError("تم إلغاء إعادة ربط الشاشة")
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        projectionLauncher.launch(MediaProjectionHelper.createScreenCaptureIntent(this))
    }
}
