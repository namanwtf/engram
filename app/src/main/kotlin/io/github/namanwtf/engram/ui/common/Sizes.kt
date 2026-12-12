package io.github.namanwtf.engram.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R

/** A file size in the phone's language ("4.7 MB"). */
@Composable
fun sizeText(bytes: Long): String {
    val locale = LocalConfiguration.current.locales[0] // observable: recomposes when the phone's language changes
    return when (sizeUnit(bytes)) {
        SizeUnit.MB -> stringResource(R.string.size_mb, String.format(locale, "%.1f", bytes / 1_048_576.0))
        SizeUnit.KB -> stringResource(R.string.size_kb, String.format(locale, "%.0f", bytes / 1024.0))
        SizeUnit.BYTES -> stringResource(R.string.size_bytes, bytes)
    }
}

/** An amount of memory given in megabytes, as gigabytes with one decimal ("1.5 GB"). */
@Composable
fun memoryText(mb: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return stringResource(R.string.models_memory, String.format(locale, "%.1f", mb / 1024.0))
}
