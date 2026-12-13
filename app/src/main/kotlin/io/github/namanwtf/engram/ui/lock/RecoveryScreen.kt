package io.github.namanwtf.engram.ui.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.state.LockModel
import io.github.namanwtf.engram.ui.state.UnlockProblem
import io.github.namanwtf.engram.ui.theme.Spacing

/** Opens the memory with the 17-word phrase: after a reset of the phone's key, or when the screen lock cannot be used. */
@Composable
fun RecoveryScreen(model: LockModel) {
    val busy by model.busy.collectAsStateWithLifecycle()
    val wrong by model.recoveryWrong.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    // typed words are kept only in memory, never in saved state, and the window is secure while they are typed (D106)
    var phrase by remember { mutableStateOf("") }
    io.github.namanwtf.engram.ui.common.SecureWhileTypingWords()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(Modifier.widthIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Text(stringResource(R.string.recovery_title), style = MaterialTheme.typography.headlineMedium)
            if (problem == UnlockProblem.KEY_LOST) {
                Text(stringResource(R.string.recovery_key_lost), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
            }
            if (problem == UnlockProblem.NO_SPACE) {
                Text(stringResource(R.string.unlock_no_space), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
            }
            Text(stringResource(R.string.recovery_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = phrase,
                onValueChange = { phrase = it },
                label = { Text(stringResource(R.string.recovery_field)) },
                isError = wrong,
                supportingText = { if (wrong) Text(stringResource(R.string.recovery_wrong)) },
                minLines = 3,
                // a password-type keyboard does not learn or suggest the words
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { model.recover(phrase) }, enabled = phrase.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)) {
                Text(stringResource(R.string.recovery_open))
            }
            if (busy) CircularProgressIndicator(Modifier.size(28.dp).align(Alignment.CenterHorizontally))
            TextButton(onClick = model::closeRecovery, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_back)) }
        }
    }
}
