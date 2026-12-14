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
            val reported=manager.maximumWindowMetrics.windowInsets
                .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars()).bottom
            val id=context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
            val resourceHeight=if(id==0) 0 else context.resources.getDimensionPixelSize(id)
            return navigationBottomInset(reported, resourceHeight, navigationMode(context))
        }
        val id = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id == 0) 0 else context.resources.getDimensionPixelSize(id)
    }

    /** Read the actual setting before the framework resource, which can describe a default mode. */
    fun navigationMode(context: Context): Int? {
        val setting=runCatching { android.provider.Settings.Secure.getInt(context.contentResolver,"navigation_mode",-1) }.getOrDefault(-1)
        if(setting in 0..2) return setting
        val id=context.resources.getIdentifier("config_navBarInteractionMode","integer","android")
        return if(id==0) null else runCatching { context.resources.getInteger(id) }.getOrNull()?.takeIf { it in 0..2 }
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
