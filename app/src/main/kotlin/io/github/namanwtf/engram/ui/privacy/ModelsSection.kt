package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.CalmTextField
import io.github.namanwtf.engram.ui.common.DialogButtons
import io.github.namanwtf.engram.ui.common.DialogText
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.GroupTitle
import io.github.namanwtf.engram.ui.common.LargeTitlePage
import io.github.namanwtf.engram.ui.common.RowButtons
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SmallButton
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.common.memoryText
import io.github.namanwtf.engram.ui.common.sizeText
import io.github.namanwtf.engram.ui.state.ImportStep
import io.github.namanwtf.engram.ui.state.ModelRow
import io.github.namanwtf.engram.ui.state.ModelsModel
import io.github.namanwtf.engram.ui.state.ModelsState
import io.github.namanwtf.engram.ui.state.SpeechCardState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** What the Models page can ask for; nothing by default. */
interface ModelsActions {
    fun pick(id: String) {}
    fun remove(id: String) {}
    fun removeSpeechModel(modelId: String) {}
    fun setAlsoHindi(on: Boolean) {}
    fun confirm(typed: String) {}
    fun cancel() {}
    fun dismiss() {}
}

/** Models, from the model: reads what is installed again each time it is shown. */
@Composable
fun ModelsScreen(model: ModelsModel, onBack: (() -> Unit)?) {
    LaunchedEffect(Unit) { model.refresh() }
    val state by model.state.collectAsStateWithLifecycle()
    val step by model.step.collectAsStateWithLifecycle()
    val host = LocalEngramHost.current
    val actions = remember(model, host) {
        object : ModelsActions {
            override fun pick(id: String) = host.pickModelFile(id)
            override fun remove(id: String) = model.remove(id)
            override fun removeSpeechModel(modelId: String) = model.removeSpeechModel(modelId)
            override fun setAlsoHindi(on: Boolean) = model.setAlsoHindi(on)
            override fun confirm(typed: String) = model.confirm(typed)
            override fun cancel() = model.cancel()
            override fun dismiss() = model.dismiss()
        }
    }
    ModelsContent(state, step, actions, onBack)
}

/**
 * Models: what reads text in pictures can do now, then one card per file with its size, licence and hash, how it was accepted, and
 * Import or Remove; then the speech models, one card each. A file without a pin is accepted only after its hash is compared and its
 * first characters typed.
 */
@Composable
fun ModelsContent(state: ModelsState, step: ImportStep, actions: ModelsActions, onBack: (() -> Unit)?) {
    val colors = MiuixTheme.colorScheme
    LargeTitlePage(title = stringResource(R.string.models_title), onBack = onBack) {
        item(key = "status") {
            SettingsGroup(first = true, footer = stringResource(R.string.models_body)) {
                when (val o = state.ocr) {
                    is ModelPacks.OcrAvailability.Ready -> {
                        val names = o.scripts.map { scriptName(it) }
                        TextRow(stringResource(R.string.models_ocr_ready, names.joinToString(", ")))
                        if (o.unusable.isNotEmpty()) {
                            val off = o.unusable.map { scriptName(it) }
                            TextRow(stringResource(R.string.models_ocr_unusable, off.joinToString(", ")), color = colors.error)
                        }
                    }
                    is ModelPacks.OcrAvailability.Mismatch -> {
                        val names = o.scripts.map { scriptName(it) }
                        TextRow(stringResource(R.string.models_ocr_mismatch, names.joinToString(", ")), color = colors.error)
                    }
                    is ModelPacks.OcrAvailability.Broken -> TextRow(
                        stringResource(R.string.models_ocr_broken, o.ids.joinToString(", ") { id -> state.rows.firstOrNull { it.spec.id == id }?.spec?.fileName ?: id }),
                        color = colors.error,
                    )
                    is ModelPacks.OcrAvailability.DeviceTooSmall -> TextRow(
                        stringResource(R.string.models_ocr_too_small, memoryText(o.needRamMb.toLong()), androidVersion(o.needSdk), memoryText(o.haveRamMb)), color = colors.error,
                    )
                    is ModelPacks.OcrAvailability.NeedsModels -> TextRow(stringResource(R.string.models_ocr_missing))
                    null -> Unit
                }
                if (state.loaded && !state.devanagariPhone) {
                    SwitchRow(
                        title = stringResource(R.string.models_also_hindi), checked = state.alsoHindi, onCheckedChange = actions::setAlsoHindi,
                        summary = stringResource(R.string.models_also_hindi_body),
                    )
                }
                (step as? ImportStep.Checking)?.let {
                    TextRow(stringResource(R.string.models_checking, roleName(it.spec)), live = true)
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
                }
            }
        }
        // files the runtime refused, or a recogniser and dictionary that do not fit, are "installed" yet must be importable again
        val ocrReimport: Set<String> = when (val o = state.ocr) {
            is ModelPacks.OcrAvailability.Broken -> o.ids.toSet()
            is ModelPacks.OcrAvailability.Mismatch -> o.scripts.flatMap { listOf(ModelPacks.recognizerId(it), ModelPacks.dictionaryId(it)) }.toSet()
            is ModelPacks.OcrAvailability.Ready -> o.unusable.flatMap { listOf(ModelPacks.recognizerId(it), ModelPacks.dictionaryId(it)) }.toSet()
            else -> emptySet()
        }
        val busy = step !is ImportStep.Idle
        for (row in state.rows) {
            item(key = "file-${row.spec.id}") {
                SettingsGroup {
                    ModelFile(row, roleName(row.spec), showNeeds = true, busy = busy, reimport = row.spec.id in ocrReimport,
                        onImport = { actions.pick(row.spec.id) }, onRemove = { actions.remove(row.spec.id) })
                }
            }
        }
        if (state.speech.isNotEmpty()) {
            // the best model that is ready and fits is the one used; a lesser one that is also ready says so
            val used = state.speech.firstOrNull { it.fits && it.state is SpeechModelState.Ready }?.modelId
            state.speech.forEachIndexed { i, card ->
                item(key = "speech-${card.modelId}") {
                    Column {
                        if (i == 0) {
                            GroupTitle(stringResource(R.string.models_speech_title))
                            Footnote(stringResource(R.string.models_speech_body), Modifier.padding(bottom = 8.dp))
                        }
                        SpeechCard(
                            card, usedOther = used != null && used != card.modelId, busy = busy,
                            onImport = { id -> actions.pick(id) }, onRemove = { id -> actions.remove(id) }, onRemoveAll = { actions.removeSpeechModel(card.modelId) },
                        )
                    }
                }
            }
        }
    }

    when (step) {
        is ImportStep.Confirm -> ConfirmHashDialog(step, actions)
        is ImportStep.Rejected -> CalmDialog(title = stringResource(R.string.models_rejected_title), onDismiss = actions::dismiss) {
            SelectionContainer { DialogText(rejection(step)) }
            DialogButtons(confirmLabel = stringResource(R.string.action_close), onConfirm = actions::dismiss, onCancel = null)
        }
        else -> Unit
    }
}

/** One speech model: what its files add up to, its memory need, each file with Import and Remove, and Remove for all of them. */
@Composable
private fun SpeechCard(card: SpeechCardState, usedOther: Boolean, busy: Boolean, onImport: (String) -> Unit, onRemove: (String) -> Unit, onRemoveAll: () -> Unit) {
    val colors = MiuixTheme.colorScheme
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
    var confirmRemove by rememberSaveable(card.modelId) { mutableStateOf(false) }
    if (confirmRemove) {
        CalmConfirmDialog(
            title = stringResource(R.string.models_speech_remove_title, name), text = stringResource(R.string.models_speech_remove_body),
            confirmLabel = stringResource(R.string.action_remove), destructive = true,
            onConfirm = { confirmRemove = false; onRemoveAll() }, onDismiss = { confirmRemove = false },
        )
    }
    // every file is installed and sound by itself, yet together they are refused: each must be importable again (activate replaces)
    val reimport = (card.state is SpeechModelState.Mismatch && card.state.pinChanged.isEmpty()) ||
        (card.state is SpeechModelState.Damaged && card.state.unopenable)
    GroupCard {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp).semantics(mergeDescendants = true) {}) {
            Text(name, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = colors.onSurface, modifier = Modifier.semantics { heading() })
            card.rows.firstOrNull()?.let { r ->
                Text(stringResource(R.string.models_needs, r.spec.licence, memoryText(card.minRamMb)), fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
            }
            Text(status, fontSize = 15.sp, color = if (problem) colors.error else colors.onSurface)
        }
        if (card.rows.any { it.status != ModelStatus.NotInstalled }) {
            RowButtons(Modifier.padding(top = 8.dp)) {
                SmallButton(
                    stringResource(R.string.models_speech_remove_all), onClick = { confirmRemove = true }, enabled = !busy, destructive = true,
                    description = stringResource(R.string.models_speech_remove_all_cd, name),
                )
            }
        }
        for (row in card.rows) {
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.dividerLine)
            ModelFile(
                row, speechRoleName(row.spec), showNeeds = false, busy = busy, reimport = reimport,
                onImport = { onImport(row.spec.id) }, onRemove = { onRemove(row.spec.id) }, label = roleName(row.spec),
            )
        }
    }
}

/**
 * The lines and buttons of one imported file, inside a card. [name] is shown; [label] names it for the buttons' content descriptions
 * (the full name, "Whisper tiny: Encoder", where the visible title is short).
 */
@Composable
private fun ModelFile(row: ModelRow, name: String, showNeeds: Boolean, busy: Boolean, reimport: Boolean, onImport: () -> Unit, onRemove: () -> Unit, label: String = name) {
    val colors = MiuixTheme.colorScheme
    val spec = row.spec
    val record = when (val st = row.status) {
        is ModelStatus.Ready -> st.record
        is ModelStatus.PinChanged -> st.record
        is ModelStatus.Damaged -> st.record
        ModelStatus.NotInstalled -> null
    }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
        if (showNeeds) Text(stringResource(R.string.models_needs, spec.licence, memoryText(spec.minRamMb.toLong())), fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (record == null) {
                    Text(stringResource(R.string.models_not_installed, spec.fileName), fontSize = 15.sp, color = colors.onSurface)
                    Text(stringResource(R.string.models_where, spec.publisherPage), fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
                } else {
                    Text(stringResource(R.string.models_installed_size, sizeText(record.size)), fontSize = 15.sp, color = colors.onSurface)
                    Text(stringResource(R.string.models_sha, record.sha256), fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariantSummary)
                    Text(
                        if (Trust.parse(record.trust) == Trust.PINNED) stringResource(R.string.models_trust_pinned)
                        else stringResource(R.string.models_trust_confirmed, Format.dateTime(record.installedAt)),
                        fontSize = 14.sp, color = colors.onSurfaceVariantSummary,
                    )
                }
            }
        }
        when (row.status) {
            is ModelStatus.PinChanged -> Text(stringResource(R.string.models_pin_changed), fontSize = 14.sp, color = colors.error)
            is ModelStatus.Damaged -> Text(stringResource(R.string.models_damaged), fontSize = 14.sp, color = colors.error)
            else -> Unit
        }
        if (!row.fits) Text(stringResource(R.string.models_unfit), fontSize = 14.sp, color = colors.error)
    }
    val canImport = (row.status !is ModelStatus.Ready || reimport) && row.fits
    if (canImport || record != null) {
        RowButtons {
            if (canImport) SmallButton(stringResource(R.string.models_import), onClick = onImport, enabled = !busy, description = stringResource(R.string.models_import_cd, label))
            if (record != null) {
                SmallButton(stringResource(R.string.action_remove), onClick = onRemove, enabled = !busy, destructive = true, description = stringResource(R.string.models_remove_cd, label))
            }
        }
    }
}

@Composable
private fun ConfirmHashDialog(s: ImportStep.Confirm, actions: ModelsActions) {
    var typed by rememberSaveable(s.staged.sha256) { mutableStateOf("") }
    val ready = typed.trim().length == ModelInventory.CONFIRM_CHARS
    // only Cancel or Accept: a tap outside must not throw away a long import
    CalmDialog(title = stringResource(R.string.models_confirm_title), onDismiss = {}) {
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(roleName(s.staged.spec), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurface)
            DialogText(stringResource(R.string.models_confirm_body))
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.models_sha, s.staged.sha256), fontFamily = FontFamily.Monospace, fontSize = 15.sp, color = MiuixTheme.colorScheme.onSurface)
                    Text(stringResource(R.string.models_confirm_size, sizeText(s.staged.size)), fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    Text(stringResource(R.string.models_confirm_page, s.staged.spec.publisherPage), fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
            CalmTextField(
                value = typed, onValueChange = { typed = it.take(ModelInventory.CONFIRM_CHARS + 2) },
                label = stringResource(R.string.models_confirm_field), singleLine = true, onCard = false,
                error = if (s.wrongTries > 0) stringResource(R.string.models_confirm_wrong) else null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
            )
        }
        DialogButtons(confirmLabel = stringResource(R.string.models_confirm_accept), onConfirm = { actions.confirm(typed) }, onCancel = actions::cancel, confirmEnabled = ready)
    }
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
