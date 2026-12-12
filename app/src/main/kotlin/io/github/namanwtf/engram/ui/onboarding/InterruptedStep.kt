package io.github.namanwtf.engram.ui.onboarding

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.ConfirmDialog
import io.github.namanwtf.engram.ui.state.OnboardingModel

/**
 * Setup was cut off after the vault was made and before the phrase was checked (the app was closed). The phrase can never be shown again,
 * and the vault is still empty, so the honest way on is to make a new one.
 */
@Composable
fun InterruptedStep(model: OnboardingModel) {
    var confirm by remember { mutableStateOf(false) }
    Text(stringResource(R.string.interrupted_title), style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.interrupted_body), style = MaterialTheme.typography.bodyLarge)
    Button(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.interrupted_restart)) }
    if (confirm) {
        ConfirmDialog(
            title = stringResource(R.string.interrupted_confirm_title),
            text = stringResource(R.string.interrupted_confirm_body),
            confirmLabel = stringResource(R.string.interrupted_restart),
            onConfirm = { confirm = false; model.startOver() },
            onDismiss = { confirm = false },
            destructive = true,
        )
    }
}
