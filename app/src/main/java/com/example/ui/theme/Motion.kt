package com.example.ui.theme

import android.animation.ValueAnimator
import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

object DuospectMotion {
    const val STEP_DURATION_MS = 200
    const val OVERLAY_DURATION_MS = 200
    const val SHEET_CONTENT_DURATION_MS = 200
    val StandardEasing: Easing = FastOutSlowInEasing

    fun effectiveDurationMs(targetMs: Int, reducedMotion: Boolean): Int {
        return if (reducedMotion) 0 else targetMs
    }
}

fun isReducedMotionEnabled(context: Context): Boolean {
    val scale = try {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
    } catch (_: Exception) {
        1f
    }
    if (scale <= 0f) return true
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()) {
        return true
    }
    return false
}

@Composable
fun rememberReducedMotionEnabled(): Boolean {
    val context = LocalContext.current
    return isReducedMotionEnabled(context)
}
