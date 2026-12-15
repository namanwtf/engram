package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.CalmTextField
import io.github.namanwtf.engram.ui.common.DialogButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** One line of text to type, for names. */
@Composable
fun TextInputDialog(title: String, label: String, initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(initial) }
    CalmDialog(
        title = title,
        onDismiss = onDismiss,
        buttons = listOf(
            DialogButton(stringResource(R.string.action_cancel), onDismiss),
            DialogButton(stringResource(R.string.action_save), { onSave(value) }, primary = true, enabled = value.isNotBlank()),
        ),
    ) {
        CalmTextField(value, { value = it }, label = label, singleLine = true, floatingLabel = true)
    }
}

/** The small grey heading of a part of "Why Engram noticed this" ("What Engram found", "Promises"), a heading to TalkBack. */
@Composable
internal fun WhyHeading(text: String) {
    Text(
        text, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
    )
}

/** A soft grey box inside the white card: one fact, one promise. */
@Composable
internal fun SoftBox(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MiuixTheme.colorScheme.secondaryVariant)
            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}
