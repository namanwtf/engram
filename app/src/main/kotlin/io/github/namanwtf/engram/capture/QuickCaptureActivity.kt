package io.github.namanwtf.engram.capture

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.core.voice.RecorderState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.ui.capture.VoiceRecordRow
import io.github.namanwtf.engram.voice.MicSource
import io.github.namanwtf.engram.voice.VoiceNotes

/**
 * A small sheet to jot a note, or record a voice note, from the Quick Settings tile or a shortcut. It is shown over the lock screen and
 * seals the note into the inbox without unlocking Engram (the note is encrypted for the sealed inbox, which this screen cannot read back).
 */
class QuickCaptureActivity : ComponentActivity() {
    private val voiceModel by lazy { ViewModelProvider(this)[QuickVoiceModel::class.java] }

    private val micAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val permanent = !granted && !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)
        voiceModel.voice(this).permissionResult(granted, permanent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        if (engram.hideInScreenshots.value) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        // while "Hide Engram in screenshots and recent apps" is on (D101), nothing typed here shows up in screenshots or the recents preview
        lifecycleScope.launch {
            engram.hideInScreenshots.collect { hide ->
                if (hide) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        val source = if (intent.getStringExtra(EXTRA_SOURCE) == CaptureSource.TILE.wire) CaptureSource.TILE else CaptureSource.MANUAL
        val voice = voiceModel.voice(this, actor = source.wire)
        setContent {
            CaptureTheme {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                    QuickCaptureSheet(
                        onSave = { text ->
                            Capturer.toast(this, Capturer.submit(this, NewCapture(source, ItemKind.NOTE, text, createdAt = Capturer.now(), actor = source.wire)))
                            finish()
                        },
                        onCancel = { finish() },
                        recording = voice.state.collectAsStateWithLifecycle().value is RecorderState.Recording,
                        voice = {
                            VoiceRecordRow(voice, onAskPermission = ::askMicrophone, onOpenSettings = ::openAppSettings)
                        },
                    )
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // leaving the sheet (home, the screen turning off, another app) ends the recording and keeps it
        if (!isChangingConfigurations) voiceModel.voice(this).stopAndSave()
    }

    private fun askMicrophone() {
        val voice = voiceModel.voice(this)
        val permission = Manifest.permission.RECORD_AUDIO
        val prefs = engram.prefs
        when {
            MicSource.hasPermission(this) -> voice.permissionResult(true, false)
            prefs.micAccessAsked && !ActivityCompat.shouldShowRequestPermissionRationale(this, permission) -> voice.needsSettings()
            else -> { prefs.micAccessAsked = true; micAccess.launch(permission) }
        }
    }

    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        try { startActivity(intent) } catch (_: Exception) { runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    }

    companion object { const val EXTRA_SOURCE = "source" }
}

/** Keeps the microphone across a rotation of the quick note. Saving runs in the app's scope, so it finishes after the sheet closes. */
class QuickVoiceModel(application: Application) : AndroidViewModel(application) {
    private var notes: VoiceNotes? = null

    fun voice(context: Context, actor: String = CaptureSource.TILE.wire): VoiceNotes = notes ?: run {
        val app = context.engram
        VoiceNotes(app, app.appScope, actor, say = { o -> say(app, o) }).also { notes = it }
    }

    private fun say(context: Context, o: VoiceNotes.Outcome) {
        when (o) {
            is VoiceNotes.Outcome.Problem -> Toast.makeText(context, o.res, Toast.LENGTH_LONG).show()
            is VoiceNotes.Outcome.Saved -> when (o.capture) {
                Capturer.Outcome.Saved -> Toast.makeText(context, R.string.voice_saved, Toast.LENGTH_SHORT).show()
                Capturer.Outcome.SourceOff -> Toast.makeText(context, R.string.voice_off, Toast.LENGTH_SHORT).show()
                else -> Capturer.toast(context, o.capture)
            }
        }
    }

    override fun onCleared() { notes?.stopAndSave() }
}

@Composable
private fun QuickCaptureSheet(onSave: (String) -> Unit, onCancel: () -> Unit, recording: Boolean, voice: @Composable () -> Unit) {
    var text by remember { mutableStateOf("") } // not saved: nothing typed here goes into the system's saved state
    val focus = remember { FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.imePadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.quick_title), style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = text, onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            placeholder = { Text(stringResource(R.string.quick_hint)) },
            minLines = 3, maxLines = 8,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        voice()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            // while recording, the recording ends only with "Stop and save" or "Discard" (leaving the screen stops and keeps it)
            TextButton(onClick = onCancel, enabled = !recording) { Text(stringResource(R.string.cancel)) }
            Button(onClick = { if (text.isNotBlank()) onSave(text.trim()) }, enabled = text.isNotBlank() && !recording) { Text(stringResource(R.string.save)) }
        }
    }
}
