package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.ai.AiErrorKind
import io.github.namanwtf.engram.core.ai.AiMode
import io.github.namanwtf.engram.core.ai.AiSettings
import io.github.namanwtf.engram.ui.common.ConfirmDialog
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.home.aiErrorRes
import io.github.namanwtf.engram.ui.state.AiModel
import io.github.namanwtf.engram.ui.state.AiStatus
import io.github.namanwtf.engram.ui.theme.Spacing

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
    SectionHeader(stringResource(R.string.ai_section))
    Text(stringResource(R.string.ai_section_body), Modifier.padding(horizontal = Spacing.m), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.padding(vertical = Spacing.xs).selectableGroup()) {
        ModeRow(R.string.ai_mode_off, null, settings.mode == AiMode.OFF) { onMode(AiMode.OFF) }
        ModeRow(R.string.ai_mode_on_device, R.string.ai_mode_on_device_body, settings.mode == AiMode.ON_DEVICE) { onMode(AiMode.ON_DEVICE) }
        ModeRow(R.string.ai_mode_cloud, R.string.ai_mode_cloud_body, settings.mode == AiMode.CLOUD) { if (settings.mode != AiMode.CLOUD) confirmCloud = true }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .toggleable(value = settings.includePersonal, enabled = settings.on, role = Role.Switch, onValueChange = onPersonal)
            .padding(horizontal = Spacing.m, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.ai_personal), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.ai_personal_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = settings.includePersonal, onCheckedChange = null, enabled = settings.on)
    }
    // D174: work may go to a cloud model only after the person says their company allows it; personal never does
    val cloud = settings.mode == AiMode.CLOUD
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .toggleable(value = settings.workInCloud, enabled = cloud, role = Role.Switch, onValueChange = { on -> if (on) confirmWork = true else onWorkInCloud(false) })
            .padding(horizontal = Spacing.m, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.ai_work), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.ai_work_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = settings.workInCloud, onCheckedChange = null, enabled = cloud)
    }
    StatusLines(settings, status, onCheck, onApproval)
    if (confirmCloud) {
        ConfirmDialog(
            title = stringResource(R.string.ai_cloud_confirm_title),
            text = stringResource(R.string.ai_cloud_confirm_body),
            confirmLabel = stringResource(R.string.ai_cloud_confirm),
            onConfirm = { confirmCloud = false; onMode(AiMode.CLOUD) },
            onDismiss = { confirmCloud = false },
        )
    }
    if (confirmWork) {
        ConfirmDialog(
            title = stringResource(R.string.ai_work_confirm_title),
            text = stringResource(R.string.ai_work_confirm_body),
            confirmLabel = stringResource(R.string.ai_work_confirm),
            onConfirm = { confirmWork = false; onWorkInCloud(true) },
            onDismiss = { confirmWork = false },
        )
    }
}

@Composable
private fun ModeRow(label: Int, body: Int?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = Spacing.m, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
            if (body != null) Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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
    Column(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.xs).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        for (l in lines) Text(l, style = MaterialTheme.typography.bodyMedium)
    }
    Row(Modifier.padding(horizontal = Spacing.s)) {
        if (status is AiStatus.Problem && status.error.kind == AiErrorKind.APPROVAL_REQUIRED && status.error.approveAction != null) {
            TextButton(onClick = { onApproval(status) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.ai_open_atom)) }
        }
        TextButton(onClick = onCheck, enabled = status != AiStatus.Checking, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.ai_check_again)) }
    }
}
