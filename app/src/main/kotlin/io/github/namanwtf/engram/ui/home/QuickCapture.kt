package io.github.namanwtf.engram.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.state.CaptureModel
import io.github.namanwtf.engram.ui.theme.Spacing

/** A line to jot something down without opening anything. Shares its text with the capture sheet. */
@Composable
fun QuickCapture(capture: CaptureModel, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = capture.text,
            onValueChange = { capture.text = it },
            placeholder = { Text(stringResource(R.string.quick_hint)) },
            modifier = Modifier.weight(1f).heightIn(min = Spacing.minTouch),
            maxLines = 4,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { capture.save() }),
        )
        IconButton(onClick = { capture.save() }, enabled = capture.text.isNotBlank() && !capture.saving, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
            Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = stringResource(R.string.quick_save))
        }
    }
}
