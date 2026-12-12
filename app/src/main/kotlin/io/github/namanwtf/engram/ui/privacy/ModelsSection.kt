package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.models.ModelInventory
import io.github.namanwtf.engram.core.models.ModelSpec
import io.github.namanwtf.engram.core.models.ModelStatus
import io.github.namanwtf.engram.core.models.StageResult
import io.github.namanwtf.engram.core.models.Trust
import io.github.namanwtf.engram.core.ocr.OcrScript
import io.github.namanwtf.engram.core.voice.SpeechModelState
import io.github.namanwtf.engram.core.voice.SpeechModels
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.memoryText
import io.github.namanwtf.engram.ui.common.sizeText
import io.github.namanwtf.engram.ui.state.ImportStep
import io.github.namanwtf.engram.ui.state.ModelRow
import io.github.namanwtf.engram.ui.state.ModelsModel
import io.github.namanwtf.engram.ui.state.SpeechCardState
import io.github.namanwtf.engram.ui.theme.Spacing

/** What is installed, its size, licence and hash, how it was accepted, and the buttons to import or remove it. */
@Composable
fun ModelsSection(model: ModelsModel) {
    LaunchedEffect(Unit) { model.refresh() }
    val state by model.state.collectAsStateWithLifecycle()
    val step by model.step.collectAsStateWithLifecycle()
    val host = LocalEngramHost.current

    SectionHeader(stringResource(R.string.models_title))
    Column(Modifier.padding(horizontal = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(stringResource(R.string.models_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when (val o = state.ocr) {
            is ModelPacks.OcrAvailability.Ready -> {
                val names = o.scripts.map { scriptName(it) }
                Text(stringResource(R.string.models_ocr_ready, names.joinToString(", ")), style = MaterialTheme.typography.bodyMedium)
                if (o.unusable.isNotEmpty()) {
                    val off = o.unusable.map { scriptName(it) }
                    Text(stringResource(R.string.models_ocr_unusable, off.joinToString(", ")), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
            is ModelPacks.OcrAvailability.Mismatch -> {
                val names = o.scripts.map { scriptName(it) }
                Text(stringResource(R.string.models_ocr_mismatch, names.joinToString(", ")), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            is ModelPacks.OcrAvailability.Broken -> Text(
                stringResource(R.string.models_ocr_broken, o.ids.joinToString(", ") { id -> state.rows.firstOrNull { it.spec.id == id }?.spec?.fileName ?: id }),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
            )
            is ModelPacks.OcrAvailability.DeviceTooSmall -> Text(
                stringResource(R.string.models_ocr_too_small, memoryText(o.needRamMb.toLong()), androidVersion(o.needSdk), memoryText(o.haveRamMb)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
            )
            is ModelPacks.OcrAvailability.NeedsModels -> Text(stringResource(R.string.models_ocr_missing), style = MaterialTheme.typography.bodyMedium)
            null -> Unit
        }
        if (state.loaded && !state.devanagariPhone) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)
                    .toggleable(value = state.alsoHindi, role = Role.Switch, onValueChange = model::setAlsoHindi),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.models_also_hindi), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.models_also_hindi_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = state.alsoHindi, onCheckedChange = null)
            }
        }
        (step as? ImportStep.Checking)?.let {
            Text(stringResource(R.string.models_checking, roleName(it.spec)), style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        // files the runtime refused, or a recogniser and dictionary that do not fit, are "installed" yet must be importable again
        val ocrReimport: Set<String> = when (val o = state.ocr) {
            is ModelPacks.OcrAvailability.Broken -> o.ids.toSet()
            is ModelPacks.OcrAvailability.Mismatch -> o.scripts.flatMap { listOf(ModelPacks.recognizerId(it), ModelPacks.dictionaryId(it)) }.toSet()
            is ModelPacks.OcrAvailability.Ready -> o.unusable.flatMap { listOf(ModelPacks.recognizerId(it), ModelPacks.dictionaryId(it)) }.toSet()
            else -> emptySet()
        }
        for (row in state.rows) ModelCard(row, busy = step !is ImportStep.Idle, reimport = row.spec.id in ocrReimport, onImport = { host.pickModelFile(row.spec.id) }, onRemove = { model.remove(row.spec.id) })

        if (state.speech.isNotEmpty()) {
            Text(stringResource(R.string.models_speech_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = Spacing.m))
            Text(stringResource(R.string.models_speech_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // the best model that is ready and fits is the one used; a lesser one that is also ready says so
            val used = state.speech.firstOrNull { it.fits && it.state is SpeechModelState.Ready }?.modelId
            for (card in state.speech) {
                SpeechCard(
                    card, usedOther = used != null && used != card.modelId, busy = step !is ImportStep.Idle,
                    onImport = { id -> host.pickModelFile(id) }, onRemove = { id -> model.remove(id) }, onRemoveAll = { model.removeSpeechModel(card.modelId) },
                )
            }
        }
    }

    when (val s = step) {
        is ImportStep.Confirm -> ConfirmHashDialog(s, model)
        is ImportStep.Rejected -> AlertDialog(
            onDismissRequest = model::dismiss,
            title = { Text(stringResource(R.string.models_rejected_title)) },
            text = { SelectionContainer { Text(rejection(s)) } },
            confirmButton = { TextButton(onClick = model::dismiss, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_close)) } },
        )
        else -> Unit
    }
}

@Composable
private fun ModelCard(row: ModelRow, busy: Boolean, reimport: Boolean, onImport: () -> Unit, onRemove: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            ModelFile(row, roleName(row.spec), showNeeds = true, busy = busy, reimport = reimport, onImport = onImport, onRemove = onRemove)
        }
    }
}

/** One speech model: what its files add up to, its memory need, each file with Import and Remove, and Remove for all of them. */
@Composable
private fun SpeechCard(card: SpeechCardState, usedOther: Boolean, busy: Boolean, onImport: (String) -> Unit, onRemove: (String) -> Unit, onRemoveAll: () -> Unit) {
    val name = speechModelName(card.modelId)
    val fileNames = { ids: List<String> -> ids.joinToString(", ") { id -> card.rows.firstOrNull { it.spec.id == id }?.spec?.fileName ?: id } }
    val problem = card.state is SpeechModelState.Damaged || card.state is SpeechModelState.Mismatch || (card.state is SpeechModelState.Ready && !card.fits)
    val status = when (val st = card.state) {
        SpeechModelState.NotInstalled -> stringResource(R.string.models_speech_not_installed)
        is SpeechModelState.Partial -> stringResource(R.string.models_speech_partial, fileNames(st.missing))
        is SpeechModelState.Ready -> when {
            !card.fits -> stringResource(R.string.models_speech_unfit, memoryText(card.minRamMb))
            usedOther -> stringResource(R.string.models_speech_ready_other)
            else -> stringResource(R.string.models_speech_ready)
        }
        is SpeechModelState.Damaged ->
            if (st.unopenable) stringResource(R.string.models_speech_unopenable)
            else pluralStringResource(R.plurals.models_speech_damaged, st.ids.size, fileNames(st.ids))
        is SpeechModelState.Mismatch ->
            if (st.pinChanged.isNotEmpty()) pluralStringResource(R.plurals.models_speech_pin_changed, st.pinChanged.size, fileNames(st.pinChanged))
            else stringResource(R.string.models_speech_mismatch)
    }
    // every file is installed and sound by itself, yet together they are refused: each must be importable again (activate replaces)
    var confirmRemove by rememberSaveable(card.modelId) { mutableStateOf(false) }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.models_speech_remove_title, name)) },
            text = { Text(stringResource(R.string.models_speech_remove_body)) },
            confirmButton = {
                TextButton(onClick = { confirmRemove = false; onRemoveAll() }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    val reimport = (card.state is SpeechModelState.Mismatch && card.state.pinChanged.isEmpty()) ||
        (card.state is SpeechModelState.Damaged && card.state.unopenable)
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            card.rows.firstOrNull()?.let { r ->
                Text(stringResource(R.string.models_needs, r.spec.licence, memoryText(card.minRamMb)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(status, style = MaterialTheme.typography.bodyMedium, color = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if (card.rows.any { it.status != ModelStatus.NotInstalled }) {
                val removeAll = stringResource(R.string.models_speech_remove_all_cd, name)
                TextButton(onClick = { confirmRemove = true }, enabled = !busy, modifier = Modifier.heightIn(min = Spacing.minTouch).semantics { contentDescription = removeAll }) {
                    Text(stringResource(R.string.models_speech_remove_all), color = MaterialTheme.colorScheme.error)
                }
            }
            for (row in card.rows) {
                HorizontalDivider(Modifier.padding(vertical = Spacing.xs))
                ModelFile(
                    row, speechRoleName(row.spec), showNeeds = false, busy = busy, reimport = reimport,
                    onImport = { onImport(row.spec.id) }, onRemove = { onRemove(row.spec.id) }, label = roleName(row.spec),
                )
            }
        }
    }
}

/**
 * The lines and buttons of one imported file. [name] is shown; [label] names it for the buttons' content descriptions (the full name,
 * "Whisper tiny: Encoder", where the visible title is short).
 */
@Composable
private fun ModelFile(row: ModelRow, name: String, showNeeds: Boolean, busy: Boolean, reimport: Boolean, onImport: () -> Unit, onRemove: () -> Unit, label: String = name) {
    val spec = row.spec
    Text(name, style = MaterialTheme.typography.titleSmall)
    if (showNeeds) Text(stringResource(R.string.models_needs, spec.licence, memoryText(spec.minRamMb.toLong())), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val record = when (val st = row.status) {
        is ModelStatus.Ready -> st.record
        is ModelStatus.PinChanged -> st.record
        is ModelStatus.Damaged -> st.record
        ModelStatus.NotInstalled -> null
    }
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            if (record == null) {
                Text(stringResource(R.string.models_not_installed, spec.fileName), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.models_where, spec.publisherPage), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(stringResource(R.string.models_installed_size, sizeText(record.size)), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.models_sha, record.sha256), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                Text(
                    if (Trust.parse(record.trust) == Trust.PINNED) stringResource(R.string.models_trust_pinned)
                    else stringResource(R.string.models_trust_confirmed, Format.dateTime(record.installedAt)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    when (row.status) {
        is ModelStatus.PinChanged -> Text(stringResource(R.string.models_pin_changed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        is ModelStatus.Damaged -> Text(stringResource(R.string.models_damaged), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        else -> Unit
    }
    if (!row.fits) Text(stringResource(R.string.models_unfit), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        val importLabel = stringResource(R.string.models_import_cd, label)
        if ((row.status !is ModelStatus.Ready || reimport) && row.fits) {
            OutlinedButton(onClick = onImport, enabled = !busy, modifier = Modifier.heightIn(min = Spacing.minTouch).semantics { contentDescription = importLabel }) {
                Text(stringResource(R.string.models_import))
            }
        }
        if (record != null) {
            val removeLabel = stringResource(R.string.models_remove_cd, label)
            TextButton(onClick = onRemove, enabled = !busy, modifier = Modifier.heightIn(min = Spacing.minTouch).semantics { contentDescription = removeLabel }) {
                Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun ConfirmHashDialog(s: ImportStep.Confirm, model: ModelsModel) {
    var typed by rememberSaveable(s.staged.sha256) { mutableStateOf("") }
    val ready = typed.trim().length == ModelInventory.CONFIRM_CHARS
    AlertDialog(
        onDismissRequest = {}, // only Cancel or Accept: a tap outside must not throw away a long import
        title = { Text(stringResource(R.string.models_confirm_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(roleName(s.staged.spec), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.models_confirm_body))
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(stringResource(R.string.models_sha, s.staged.sha256), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.models_confirm_size, sizeText(s.staged.size)), style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.models_confirm_page, s.staged.spec.publisherPage), style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it.take(ModelInventory.CONFIRM_CHARS + 2) },
                    label = { Text(stringResource(R.string.models_confirm_field)) },
                    singleLine = true,
                    isError = s.wrongTries > 0,
                    supportingText = if (s.wrongTries > 0) ({ Text(stringResource(R.string.models_confirm_wrong)) }) else null,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { model.confirm(typed) }, enabled = ready, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.models_confirm_accept)) }
        },
        dismissButton = { TextButton(onClick = model::cancel, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun rejection(s: ImportStep.Rejected): String = when (s.reason) {
    StageResult.Reason.HASH_MISMATCH -> stringResource(R.string.models_rejected_hash, s.detail)
    StageResult.Reason.SIZE_MISMATCH -> stringResource(R.string.models_rejected_size)
    StageResult.Reason.TOO_LARGE -> stringResource(R.string.models_rejected_large)
    StageResult.Reason.EMPTY -> stringResource(R.string.models_rejected_empty)
    StageResult.Reason.NOT_ONNX, StageResult.Reason.NOT_TEXT, StageResult.Reason.UNKNOWN_MODEL -> stringResource(R.string.models_rejected_format)
    StageResult.Reason.READ_FAILED -> stringResource(R.string.models_rejected_read)
    StageResult.Reason.DISK -> stringResource(R.string.models_rejected_disk)
}

@Composable
private fun scriptName(s: OcrScript): String = stringResource(if (s == OcrScript.LATIN) R.string.models_script_latin else R.string.models_script_devanagari)

/** A translated name for a pin-table entry (the table's own "purpose" text is English and stays in the docs). */
@Composable
private fun roleName(m: ModelSpec): String {
    val model = m.model ?: return ocrRoleName(m)
    return stringResource(R.string.models_speech_file, speechModelName(model), speechRoleName(m))
}

@Composable
private fun speechModelName(id: String): String = when (id) {
    SpeechModels.BASE -> stringResource(R.string.speech_model_base)
    SpeechModels.TINY -> stringResource(R.string.speech_model_tiny)
    else -> id
}

@Composable
private fun speechRoleName(m: ModelSpec): String = stringResource(
    when (m.role) {
        SpeechModels.ROLE_ENCODER -> R.string.models_role_speech_encoder
        SpeechModels.ROLE_DECODER -> R.string.models_role_speech_decoder
        SpeechModels.ROLE_DECODER_WITH_PAST -> R.string.models_role_speech_decoder_with_past
        SpeechModels.ROLE_TOKENIZER -> R.string.models_role_speech_tokenizer
        SpeechModels.ROLE_GENERATION_CONFIG -> R.string.models_role_speech_generation
        else -> R.string.models_role_other
    },
)

@Composable
private fun ocrRoleName(m: ModelSpec): String = stringResource(
    when (m.role to OcrScript.parse(m.script)) {
        "detector" to null -> R.string.models_role_detector
        "recognizer" to OcrScript.LATIN -> R.string.models_role_recognizer_latin
        "recognizer" to OcrScript.DEVANAGARI -> R.string.models_role_recognizer_devanagari
        "dictionary" to OcrScript.LATIN -> R.string.models_role_dictionary_latin
        "dictionary" to OcrScript.DEVANAGARI -> R.string.models_role_dictionary_devanagari
        else -> R.string.models_role_other
    },
)

/** "8.0" for API 26 and so on, for the few levels a model may need. */
private fun androidVersion(sdk: Int): String = when (sdk) {
    26 -> "8.0"; 27 -> "8.1"; 28 -> "9"; 29 -> "10"; 30 -> "11"; 31 -> "12"; 32 -> "12L"; 33 -> "13"; 34 -> "14"; 35 -> "15"; 36 -> "16"
    else -> sdk.toString()
}
