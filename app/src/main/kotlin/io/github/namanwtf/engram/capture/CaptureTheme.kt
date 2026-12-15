package io.github.namanwtf.engram.capture

import androidx.compose.runtime.Composable
import io.github.namanwtf.engram.ui.theme.EngramTheme

/** The small capture sheet uses the app's own theme (D201): the same colours on every phone, no wallpaper colours. */
@Composable
internal fun CaptureTheme(content: @Composable () -> Unit) = EngramTheme(content = content)
