package io.github.namanwtf.engram.ui.onboarding

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.state.OnboardingModel
import io.github.namanwtf.engram.ui.theme.Spacing

/** The phrase, once. Large and selectable so it is easy to copy by hand. It is never stored, and this is the last place it can be read. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhraseStep(model: OnboardingModel) {
    val words by model.words.collectAsStateWithLifecycle()

    Text(stringResource(R.string.phrase_title), style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.phrase_body), style = MaterialTheme.typography.bodyLarge)

    SelectionContainer {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            words.forEachIndexed { i, w ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.semantics { contentDescription = "${i + 1}. $w" },
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp).widthIn(min = 120.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f))
                        Text(w, style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium))
                    }
                }
            }
        }
    }

    Text(stringResource(R.string.phrase_warning), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(onClick = model::wroteItDown, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Text(stringResource(R.string.phrase_wrote_it))
    }
}
