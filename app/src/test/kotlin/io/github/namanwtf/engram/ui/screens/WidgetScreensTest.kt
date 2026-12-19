package io.github.namanwtf.engram.ui.screens

import android.app.Activity
import android.app.Application
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.widget.FrameLayout
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.namanwtf.engram.capture.CaptureWidget
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The home-screen widget (D400) as a launcher draws it: the widget's own RemoteViews applied (the same layout is the picker's preview),
 * three cells by one on a phone, over a plain wallpaper, light and dark. `widget-capture-light.png`, `widget-capture-dark.png`.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class WidgetScreensTest(private val dark: Boolean) {
    init { RuntimeEnvironment.setQualifiers("w411dp-h891dp" + (if (dark) "-night" else "-notnight") + "-hdpi") }

    private val dir = File(System.getProperty("engram.screens") ?: "build/screens")

    @Test fun theWidgetOnAHomeScreen() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val wallpaper = FrameLayout(activity).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                if (dark) intArrayOf(0xFF1B2A3A.toInt(), 0xFF2E1F33.toInt()) else intArrayOf(0xFFB9D3EE.toInt(), 0xFFE9D8F2.toInt()))
            setPadding(dp(24), dp(32), dp(24), dp(32))
        }
        val cell = FrameLayout(activity)
        wallpaper.addView(cell, FrameLayout.LayoutParams(dp(276), dp(72)))
        cell.addView(CaptureWidget.views(activity).apply(activity, cell), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        activity.setContentView(wallpaper, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        wallpaper.captureRoboImage(File(dir, "widget-capture-${if (dark) "dark" else "light"}.png").path, RoborazziOptions())
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun params(): List<Array<Any>> = listOf(arrayOf<Any>(false), arrayOf<Any>(true))
    }
}
