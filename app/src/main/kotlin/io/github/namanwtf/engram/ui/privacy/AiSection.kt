package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiErrorKind
import io.github.namanwtf.engram.core.ai.AiMode
import io.github.namanwtf.engram.core.ai.AiSettings
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.common.ChoiceRow
import io.github.namanwtf.engram.ui.common.InfoDialog
import io.github.namanwtf.engram.ui.common.LearnMoreRow
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.home.aiErrorRes
import io.github.namanwtf.engram.ui.state.AiModel
import io.github.namanwtf.engram.ui.state.AiStatus
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Settings > Privacy, "AI from Atom" (D110): off, on-device only, or cloud allowed after a plain confirmation; and what Atom says now. */
@Composable
fun AiSection(model: AiModel) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val status by model.status.collectAsStateWithLifecycle()
    // when the section is shown only the package manager is read; Atom is bound for ai.info only on "Check again" (or when AI is
    // switched on), and the last answer is shown meanwhile
    LaunchedEffect(Unit) { model.showStatus() }
    AiSectionContent(settings, status, onMode = model::setMode, onPersonal = model::setIncludePersonal, onCheck = model::checkAgain,
        onApproval = { s -> model.openApproval(s.error, s.provider) }, onWorkInCloud = model::setWorkInCloud)
}

/**
 * The AI of Privacy (D110, D225): off, on-device only, or cloud allowed after a plain confirmation, as one choice; the two switches with
 * a short line each and the long reason behind their About button; and what Atom says now, with Check again.
 */
@Composable
fun AiSectionContent(
    settings: AiSettings,
    status: AiStatus,
    onMode: (AiMode) -> Unit,
    onPersonal: (Boolean) -> Unit,
    onCheck: () -> Unit,
    onApproval: (AiStatus.Problem) -> Unit,
    onWorkInCloud: (Boolean) -> Unit = {},
) {
    var confirmCloud by rememberSaveable { mutableStateOf(false) }
    var confirmWork by rememberSaveable { mutableStateOf(false) }
    var about by rememberSaveable { mutableStateOf<Int?>(null) }
    Column {
        SettingsGroup(title = stringResource(R.string.ai_section)) {
            // only the three choices are one radio group to TalkBack; "Learn more" under them is a plain row
            Column(Modifier.selectableGroup()) {
                ChoiceRow(stringResource(R.string.ai_mode_off), settings.mode == AiMode.OFF, onClick = { onMode(AiMode.OFF) })
                ChoiceRow(
                    stringResource(R.string.ai_mode_on_device), settings.mode == AiMode.ON_DEVICE, onClick = { onMode(AiMode.ON_DEVICE) },
                    summary = stringResource(R.string.ai_mode_on_device_body),
                )
                ChoiceRow(
                    stringResource(R.string.ai_mode_cloud), settings.mode == AiMode.CLOUD, onClick = { if (settings.mode != AiMode.CLOUD) confirmCloud = true },
                    summary = stringResource(R.string.ai_mode_cloud_body),
                )
            }
            LearnMoreRow(title = stringResource(R.string.ai_section), body = stringResource(R.string.ai_section_body))
        }
        // D174: work may go to a cloud model only after the person says their company allows it; personal never does
        val cloud = settings.mode == AiMode.CLOUD
        SettingsGroup {
            SwitchRow(
                title = stringResource(R.string.ai_personal), checked = settings.includePersonal, onCheckedChange = onPersonal, enabled = settings.on,
                summary = stringResource(R.string.ai_personal_short),
                info = { about = R.string.ai_personal_body }, infoDescription = stringResource(R.string.ui_about_source, stringResource(R.string.ai_personal)),
            )
            SwitchRow(
                title = stringResource(R.string.ai_work), checked = settings.workInCloud, enabled = cloud,
                onCheckedChange = { on -> if (on) confirmWork = true else onWorkInCloud(false) },
                summary = stringResource(R.string.ai_work_short),
                info = { about = R.string.ai_work_body }, infoDescription = stringResource(R.string.ui_about_source, stringResource(R.string.ai_work)),
            )
        }
        StatusLines(settings, status, onCheck, onApproval)
    }
    about?.let { res ->
        InfoDialog(title = stringResource(if (res == R.string.ai_work_body) R.string.ai_work else R.string.ai_personal), body = stringResource(res), onDismiss = { about = null })
    }
    if (confirmCloud) {
        CalmConfirmDialog(
            title = stringResource(R.string.ai_cloud_confirm_title),
            text = stringResource(R.string.ai_cloud_confirm_body),
            confirmLabel = stringResource(R.string.ai_cloud_confirm),
            onConfirm = { confirmCloud = false; onMode(AiMode.CLOUD) },
            onDismiss = { confirmCloud = false },
        )
    }
    if (confirmWork) {
        CalmConfirmDialog(
            title = stringResource(R.string.ai_work_confirm_title),
            text = stringResource(R.string.ai_work_confirm_body),
            confirmLabel = stringResource(R.string.ai_work_confirm),
            onConfirm = { confirmWork = false; onWorkInCloud(true) },
            onDismiss = { confirmWork = false },
        )
    }
}

@Composable
private fun StatusLines(settings: AiSettings, status: AiStatus, onCheck: () -> Unit, onApproval: (AiStatus.Problem) -> Unit) {
    val lines = buildList {
        when (status) {
            AiStatus.Checking -> add(stringResource(R.string.ai_status_checking))
            AiStatus.NotInstalled -> add(stringResource(R.string.ai_status_not_installed))
            AiStatus.NoAi -> add(stringResource(R.string.ai_status_no_ai))
            AiStatus.CertMismatch -> add(stringResource(R.string.ai_status_cert))
            AiStatus.Unverified -> add(stringResource(R.string.ai_status_unverified))
            AiStatus.Found -> add(stringResource(if (settings.on) R.string.ai_status_found_on else R.string.ai_status_found))
            is AiStatus.Ready -> {
                val local = status.info.onDevice
                val cloud = status.info.cloud
                if (local.isNotEmpty()) add(stringResource(R.string.ai_status_ready_local, local.joinToString(", ") { it.name }))
                if (cloud.isNotEmpty() && settings.mode == AiMode.CLOUD) {
                    add(stringResource(R.string.ai_status_ready_cloud, cloud.joinToString(", ") { m -> m.provider?.let { "${m.name} ($it)" } ?: m.name }))
                }
                if (local.isEmpty() && (settings.mode == AiMode.ON_DEVICE || cloud.isEmpty())) {
                    add(stringResource(if (cloud.isEmpty()) R.string.ai_status_no_models else R.string.ai_status_no_local))
                }
            }
            is AiStatus.Problem -> add(stringResource(aiErrorRes(status.error)))
        }
    }
    SettingsGroup {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            for (l in lines) Text(l, fontSize = 15.sp, color = MiuixTheme.colorScheme.onSurface)
        }
        if (status is AiStatus.Problem && status.error.kind == AiErrorKind.APPROVAL_REQUIRED && status.error.approveAction != null) {
            ArrowRow(title = stringResource(R.string.ai_open_atom), onClick = { onApproval(status) })
        }
        ArrowRow(title = stringResource(R.string.ai_check_again), onClick = onCheck, enabled = status != AiStatus.Checking)
    }
}
