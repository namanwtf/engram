package io.github.namanwtf.engram.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.state.OnboardingModel
import io.github.namanwtf.engram.ui.theme.Spacing

/** Asks for three of the words, so a phrase that was copied wrongly is found now and not on the day it is needed. */
@Composable
fun VerifyStep(model: OnboardingModel) {
    val challenge by model.challenge.collectAsStateWithLifecycle()
    val wrong by model.wrongWords.collectAsStateWithLifecycle()
    // typed words stay in memory only
    val answers = remember(challenge) { mutableStateListOf(*Array(challenge.size) { "" }) }

    Text(stringResource(R.string.verify_title), style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.verify_body), style = MaterialTheme.typography.bodyLarge)

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        challenge.forEachIndexed { i, index ->
            OutlinedTextField(
                value = answers.getOrElse(i) { "" },
                onValueChange = { if (i < answers.size) answers[i] = it },
                label = { Text(stringResource(R.string.verify_word_n, index + 1)) },
                singleLine = true,
                isError = wrong,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password,
                    imeAction = if (i == challenge.lastIndex) ImeAction.Done else ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (wrong) Text(stringResource(R.string.verify_wrong), color = MaterialTheme.colorScheme.error)

    Button(
        onClick = { model.verify(answers.toList()) },
        enabled = answers.all { it.isNotBlank() },
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { Text(stringResource(R.string.action_continue)) }
    TextButton(onClick = model::backToPhrase, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.verify_show_again)) }
}
