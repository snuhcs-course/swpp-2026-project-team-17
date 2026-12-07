package dev.gazedot

import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.view.WindowManager

internal object DisplaySpace {
    @Suppress("DEPRECATION")
    fun bounds(context: Context): Rect {
        val manager = context.getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= 30) return manager.maximumWindowMetrics.bounds
        val size = Point()
        manager.defaultDisplay.getRealSize(size)
        return Rect(0, 0, size.x, size.y)
    }

    @Suppress("DEPRECATION")
    fun navigationBarBottomInset(context: Context): Int {
        val manager = context.getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= 30) {
            return manager.maximumWindowMetrics.windowInsets
                .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars()).bottom
        }
        val id = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id == 0) 0 else context.resources.getDimensionPixelSize(id)
    }

    /** Status-bar height in full-display pixels, reported even while an app hides the bar. */
    @Suppress("DEPRECATION")
    fun statusBarTopInset(context: Context): Int {
        val manager = context.getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= 30) {
            return manager.maximumWindowMetrics.windowInsets
                .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.statusBars()).top
        }
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id == 0) 0 else context.resources.getDimensionPixelSize(id)
    }
}
