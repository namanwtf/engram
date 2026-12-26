package io.github.namanwtf.engram.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.lock.rememberOwnerGate
import io.github.namanwtf.engram.core.ai.AiErrorKind
import io.github.namanwtf.engram.core.ai.AiSettings
import io.github.namanwtf.engram.core.ai.DigestCounts
import io.github.namanwtf.engram.core.voice.SpeechModelState
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.LearnMoreRow
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.memory.aiErrorRes
import io.github.namanwtf.engram.ui.privacy.scriptName
import io.github.namanwtf.engram.ui.privacy.speechModelName
import io.github.namanwtf.engram.ui.state.AiModel
import io.github.namanwtf.engram.ui.state.AiStatus
import io.github.namanwtf.engram.ui.state.ModelsModel
import io.github.namanwtf.engram.ui.state.ModelsState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** AI and reading, from the models: Atom is looked up when the page is shown (D373), and the reading files are read again. */
@Composable
fun AiReadingScreen(ai: AiModel, models: ModelsModel, onBack: (() -> Unit)?, onOpenPage: (SettingsPage) -> Unit) {
    val settings by ai.settings.collectAsStateWithLifecycle()
    val status by ai.status.collectAsStateWithLifecycle()
    val reading by models.state.collectAsStateWithLifecycle()
    val summaries by ai.summaries.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        ai.pageShown()
        models.refresh()
    }
    // online AI on gives lasting access: confirm it's you when opening Engram did not (D436)
    val gate = rememberOwnerGate(stringResource(R.string.grant_prompt_title))
    AiReadingContent(
        settings, status, reading, onUse = ai::setUse, onCheck = ai::checkAgain, onAllowCloud = { on -> gate.grant(on, ai::setAllowCloud) },
        onApproval = { s -> ai.openApproval(s.error, s.provider) }, onOpenFiles = { onOpenPage(SettingsPage.MODELS) }, onBack = onBack,
        summaries = summaries,
    )
}

/**
 * Settings, AI and reading (D370, D373, D374): what Atom says now, the one switch "Use Atom's AI" with what it sends behind Learn more,
 * and how Engram reads text in pictures and voice on this phone, as two status lines and the row to the reading files. No choice of
 * mode or model: every request asks for Atom's on-device model only.
 */
@Composable
fun AiReadingContent(
    settings: AiSettings,
    status: AiStatus,
    reading: ModelsState,
    onUse: (Boolean) -> Unit,
    onCheck: () -> Unit,
    onApproval: (AiStatus.Problem) -> Unit,
    onOpenFiles: () -> Unit,
    onBack: (() -> Unit)?,
    /** How many captures Atom summarised and how many wait (D394); the line is shown while the switch is on. */
    summaries: DigestCounts? = null,
    /** "Let Atom use a cloud model" (D418). */
    onAllowCloud: (Boolean) -> Unit = {},
) {
    LazyTitlePage(title = stringResource(R.string.settings_ai_reading), onBack = onBack) {
        item(key = "atom") {
            SettingsGroup(title = stringResource(R.string.ai_group_atom), first = true, footer = stringResource(R.string.ai_use_body)) {
                val (title, body) = atomLine(settings, status)
                StatusRow(title, body, live = true)
                SwitchRow(title = stringResource(R.string.ai_use), checked = settings.on, onCheckedChange = onUse)
                if (settings.on) {
                    SwitchRow(
                        title = stringResource(R.string.ai_allow_cloud), checked = settings.allowCloud, onCheckedChange = onAllowCloud,
                        summary = stringResource(R.string.ai_allow_cloud_body),
                    )
                }
                if (settings.on && summaries != null) StatusRow(stringResource(R.string.ai_summaries), summariesLine(summaries), live = true)
                if (status is AiStatus.Problem && status.error.kind == AiErrorKind.APPROVAL_REQUIRED && status.error.approveAction != null) {
                    ArrowRow(title = stringResource(R.string.ai_open_atom), onClick = { onApproval(status) })
                }
                ArrowRow(title = stringResource(R.string.ai_check_again), onClick = onCheck, enabled = status != AiStatus.Checking)
                LearnMoreRow(title = stringResource(R.string.ai_what_goes_title), body = stringResource(R.string.ai_what_goes_body))
            }
        }
        item(key = "reading") {
            SettingsGroup(title = stringResource(R.string.reading_group), footer = stringResource(R.string.reading_files_body)) {
                val pictures = picturesLine(reading)
                StatusRow(stringResource(R.string.reading_pictures), pictures.first, bodyColor = pictures.second)
                val voice = voiceLine(reading)
                StatusRow(stringResource(R.string.reading_voice), voice.first, bodyColor = voice.second)
                ArrowRow(title = stringResource(R.string.reading_files), onClick = onOpenFiles)
            }
        }
    }
}

/** The line about Atom: a title and what it means (D373). Only the package manager is read until Atom is asked for `ai.info`. */
@Composable
internal fun atomLine(settings: AiSettings, status: AiStatus): Pair<String, String?> = when (status) {
    AiStatus.Checking -> stringResource(R.string.ai_status_checking) to null
    AiStatus.NotInstalled -> stringResource(R.string.ai_status_not_installed) to stringResource(R.string.ai_status_not_installed_body)
    AiStatus.NoAi -> stringResource(R.string.ai_status_not_set_up) to stringResource(R.string.ai_status_no_ai)
    AiStatus.CertMismatch -> stringResource(R.string.ai_status_cert_title) to stringResource(R.string.ai_status_cert)
    AiStatus.Unverified -> stringResource(R.string.ai_status_unverified_title) to stringResource(R.string.ai_status_unverified)
    AiStatus.Found -> stringResource(R.string.ai_status_installed) to
        stringResource(if (settings.on) R.string.ai_status_found_on else R.string.ai_status_off_body)
    is AiStatus.Ready -> {
        val local = status.info.onDevice
        val all = status.info.models
        when {
            settings.on && settings.allowCloud && all.isNotEmpty() ->
                stringResource(R.string.ai_status_using_cloud) to stringResource(R.string.ai_status_ready_models, all.joinToString(", ") { it.name })
            local.isEmpty() -> stringResource(R.string.ai_status_not_set_up) to stringResource(R.string.ai_status_no_local)
            settings.on -> stringResource(R.string.ai_status_using) to stringResource(R.string.ai_status_ready_local, local.joinToString(", ") { it.name })
            else -> stringResource(R.string.ai_status_ready_off) to stringResource(R.string.ai_status_off_body)
        }
    }
    is AiStatus.Problem -> when (status.error.kind) {
        AiErrorKind.APPROVAL_REQUIRED -> stringResource(R.string.ai_status_needs_ok) to stringResource(R.string.ai_err_approval)
        AiErrorKind.NOT_AVAILABLE, AiErrorKind.CLOUD_REFUSED, AiErrorKind.USER_DISABLED ->
            stringResource(R.string.ai_status_not_set_up) to stringResource(aiErrorRes(status.error))
        else -> stringResource(R.string.ai_status_problem) to stringResource(aiErrorRes(status.error))
    }
}

/** "12 captures summarised by Atom · 3 waiting", or that there are none yet (D394, D418). */
@Composable
private fun summariesLine(c: DigestCounts): String {
    if (c.done == 0 && c.waiting == 0) return stringResource(R.string.ai_summaries_none)
    return listOfNotNull(
        pluralStringResource(R.plurals.ai_summaries_done, c.done, c.done),
        if (c.waiting > 0) pluralStringResource(R.plurals.ai_summaries_waiting, c.waiting, c.waiting) else null,
    ).joinToString(" · ")
}

/** Text in pictures, read by Engram's own bundled English reader on this phone (D449), or by Atom when you use its AI: ready, or what stops it. */
@Composable
private fun picturesLine(s: ModelsState): Pair<String, Color?> {
    val error = MiuixTheme.colorScheme.error
    return when (val o = s.ocr) {
        null -> stringResource(R.string.reading_checking) to null
        is ModelPacks.OcrAvailability.Ready -> stringResource(R.string.reading_pictures_ready, o.scripts.map { scriptName(it) }.joinToString(", ")) to null
        is ModelPacks.OcrAvailability.NeedsModels -> stringResource(R.string.reading_needs_files) to null
        is ModelPacks.OcrAvailability.Mismatch, is ModelPacks.OcrAvailability.Broken -> stringResource(R.string.reading_import_again) to error
        is ModelPacks.OcrAvailability.DeviceTooSmall -> stringResource(R.string.reading_not_on_phone) to null
    }
}

/** Voice notes to text, written out by Engram on this phone (D374): the model used, or what stops it. */
@Composable
private fun voiceLine(s: ModelsState): Pair<String, Color?> {
    if (!s.loaded) return stringResource(R.string.reading_checking) to null
    val used = s.speech.firstOrNull { it.fits && it.state is SpeechModelState.Ready }
    return when {
        used != null -> stringResource(R.string.reading_voice_ready, speechModelName(used.modelId)) to null
        s.speech.any { it.state is SpeechModelState.Damaged || it.state is SpeechModelState.Mismatch } ->
            stringResource(R.string.reading_import_again) to MiuixTheme.colorScheme.error
        s.speech.any { it.state is SpeechModelState.Ready } -> stringResource(R.string.reading_not_on_phone) to null
        else -> stringResource(R.string.reading_needs_files) to null
    }
}

/** A status that cannot be tapped: [title], and under it [body] in grey; one TalkBack node, read out when it changes if [live]. */
@Composable
internal fun StatusRow(title: String, body: String?, live: Boolean = false, bodyColor: Color? = null) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) { if (live) liveRegion = LiveRegionMode.Polite },
    ) {
        Text(title, fontSize = 16.sp, color = MiuixTheme.colorScheme.onSurface)
        if (body != null) {
            Text(body, fontSize = 14.sp, color = bodyColor ?: MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(top = 2.dp))
        }
    }
}
