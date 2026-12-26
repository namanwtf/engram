package io.github.namanwtf.engram.ui.common

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The translucent "glass" chrome (D446), Engram's version of Atom's frosted bars: a bar is a tint of the page colour that lets what
 * scrolls under it show through, and, where the phone can afford it, a GPU blur of that content. The blur is real backdrop blur that
 * re-renders only when the content behind it moves; when it is off (battery saver, Android 11 or older, a low-RAM phone, the screenshot
 * runtime, or the person's own switch) the same bar is a plain translucent tint of the same colour — never a different look, and nothing
 * extra to draw. The numbers mirror Atom's so the two apps of the suite read the same.
 */
object EngramGlass {
    val BlurRadius: Dp = 24.dp
    const val Noise: Float = 0f

    /** How much page colour tints the blur: a touch lighter on a dark page, so the frost stays legible without going milky. */
    fun tintAlpha(color: Color): Float = if (color.isDark()) 0.74f else 0.66f

    /** The tint used when there is no blur (the whole bar): nearly opaque, so titles and icons over it stay legible on their own. */
    fun fallbackAlpha(color: Color): Float = if (color.isDark()) 0.96f else 0.95f

    private fun Color.isDark(): Boolean = luminance() < 0.5f
}

/** The glass state shared between the content a bar blurs ([glassSource]) and the bar itself ([glassBar]); null where no bar is drawn. */
val LocalGlassState = staticCompositionLocalOf<HazeState?> { null }

/** The person's "Translucent bars" switch (D446); true by default. The blur is also gated on the phone being able to afford it. */
val LocalBlurBars = staticCompositionLocalOf { true }

/** A fresh glass state for one list-and-bar pane. */
@Composable
fun rememberGlassState(): HazeState = rememberHazeState()

/** Marks the content a glass bar blurs. Cheap; it only records where the content is. */
fun Modifier.glassSource(state: HazeState): Modifier = hazeSource(state)

enum class GlassEdge { Top, Bottom }

/**
 * Whether real backdrop blur runs right now: the person's switch is on, the phone is Android 12 or newer, not in battery saver, not a
 * low-RAM phone, and not the screenshot runtime (which has no GPU). Off, a bar is a plain translucent tint instead.
 */
@Composable
fun glassBlurOn(): Boolean {
    if (Build.FINGERPRINT == "robolectric") return false
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    if (!LocalBlurBars.current) return false
    val context = LocalContext.current
    val lowRam = remember(context) { context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true }
    if (lowRam) return false
    return !rememberPowerSaveMode()
}

/**
 * Draws a bar as glass over [state]'s content: a backdrop blur tinted with the page colour when [glassBlurOn], otherwise a plain
 * translucent tint of the same colour. A hairline sits on the content edge ([GlassEdge.Bottom]: the top of a bottom bar) so the bar and
 * the list never blur into one. When the blur is off nothing from the blur library is touched, so it is safe on a phone without a GPU.
 */
@Composable
fun Modifier.glassBar(state: HazeState, edge: GlassEdge): Modifier {
    val base = MaterialTheme.colorScheme.background
    val hairline = MiuixTheme.colorScheme.dividerLine
    val blur = glassBlurOn()
    val body = if (blur) {
        val style = remember(base) {
            HazeBlurStyle {
                blurEnabled(true)
                blurRadius(EngramGlass.BlurRadius)
                noiseFactor(EngramGlass.Noise)
                backgroundColor(base)
                colorEffects(listOf(HazeColorEffect.tint(base.copy(alpha = EngramGlass.tintAlpha(base)))))
                fallbackColorEffect(HazeColorEffect.tint(base.copy(alpha = EngramGlass.fallbackAlpha(base))))
            }
        }
        hazeBlur(HazeInput.Sources(state), style)
    } else {
        background(base.copy(alpha = EngramGlass.fallbackAlpha(base)))
    }
    return body.drawBehind {
        val y = if (edge == GlassEdge.Top) size.height else 0f
        drawLine(hairline, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
    }
}

/** Battery-saver state, observed only while the calling UI is on screen. */
@Composable
fun rememberPowerSaveMode(): Boolean {
    val context = LocalContext.current
    val power = remember { context.getSystemService(PowerManager::class.java) }
    var saving by remember { mutableStateOf(power?.isPowerSaveMode == true) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { saving = power?.isPowerSaveMode == true }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    return saving
}
