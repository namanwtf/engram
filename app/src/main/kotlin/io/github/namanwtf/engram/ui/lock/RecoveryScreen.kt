package io.github.namanwtf.engram.ui.lock

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.CalmPage
import io.github.namanwtf.engram.ui.common.CalmText
import io.github.namanwtf.engram.ui.common.CalmTextField
import io.github.namanwtf.engram.ui.common.CalmTitle
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.MainButton
import io.github.namanwtf.engram.ui.common.QuietTextButton
import io.github.namanwtf.engram.ui.common.SecureWhileTypingWords
import io.github.namanwtf.engram.ui.state.LockModel
import io.github.namanwtf.engram.ui.state.UnlockProblem
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Opens the memory with the 17-word phrase: after a reset of the phone's key, or when the screen lock cannot be used. */
@Composable
fun RecoveryScreen(model: LockModel) {
    val busy by model.busy.collectAsStateWithLifecycle()
    val wrong by model.recoveryWrong.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    // typed words are kept only in memory, never in saved state, and the window is secure while they are typed (D106)
    var phrase by remember { mutableStateOf("") }
    SecureWhileTypingWords()
    RecoveryContent(busy, wrong, problem, phrase, onPhrase = { phrase = it }, onOpen = { model.recover(phrase) }, onBack = model::closeRecovery)
}

/**
 * The backup-words page in the calm look of the lock screen (D229): the key icon, the title, why it is asked for (in red when the
 * phone's key is gone or there is no room to finish), the words in one white field, "Open my memory" and "Back" at the foot.
 */
@Composable
fun RecoveryContent(
    busy: Boolean,
    wrong: Boolean,
    problem: UnlockProblem,
    phrase: String,
    onPhrase: (String) -> Unit,
    onOpen: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    CalmPage(
        badge = Icons.Outlined.Key,
        top = {
            CalmTitle(stringResource(R.string.recovery_title))
            if (problem == UnlockProblem.KEY_LOST) CalmText(stringResource(R.string.recovery_key_lost), color = colors.error)
            if (problem == UnlockProblem.NO_SPACE) CalmText(stringResource(R.string.unlock_no_space), color = colors.error)
            CalmText(stringResource(R.string.recovery_body))
            // a white card around the grey field, so it stands out on the grey page
            GroupCard {
                CalmTextField(
                    value = phrase, onValueChange = onPhrase, label = stringResource(R.string.recovery_field), minLines = 3, words = true,
                    error = if (wrong) stringResource(R.string.recovery_wrong) else null, modifier = Modifier.padding(12.dp),
                )
            }
        },
        bottom = {
            MainButton(stringResource(R.string.recovery_open), onOpen, enabled = phrase.isNotBlank(), busy = busy)
            QuietTextButton(stringResource(R.string.action_back), onBack)
        },
    )
}
