package io.github.namanwtf.engram.ui.state

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What Settings > Backup shows. */
sealed interface BackupView {
    /** The words are hidden; a screen-lock check shows them. */
    data object Hidden : BackupView
    data object Loading : BackupView
    data class Shown(val words: List<String>) : BackupView
    /** This memory keeps no words (made before 0.2.0, or the words no longer match): new ones can be made. */
    data object None : BackupView
    data object Failed : BackupView
}

/**
 * Settings > Backup (D100): the backup words, read from inside the open memory after a fresh check of the screen lock, shown until the
 * screen is left. They live in this object's memory only while shown (never in saved state) and are dropped on [hide] and at lock.
 */
class BackupModel(private val c: AppController, private val scope: CoroutineScope) {
    private val _view = MutableStateFlow<BackupView>(BackupView.Hidden)
    val view: StateFlow<BackupView> = _view

    /** The screen-lock check passed (or the phone has none, D20): read the words. */
    fun reveal() {
        if (_view.value is BackupView.Loading) return
        _view.value = BackupView.Loading
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { c.vault.backupWords() } }
            _view.value = r.fold({ p -> if (p == null) BackupView.None else BackupView.Shown(p.split(' ').filter { it.isNotEmpty() }) }, { BackupView.Failed })
        }
    }

    /** New words for this memory (after a check). The old words, if any, stop working. */
    fun makeNew() {
        _view.value = BackupView.Loading
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { c.vault.newBackupWords() } }
            _view.value = r.fold({ p -> BackupView.Shown(p.split(' ').filter { it.isNotEmpty() }) }, { BackupView.Failed })
            if (r.isSuccess) { c.prefs.backupCardGone = false; c.changed() } // a new set: the card is shown again until saved
        }
    }

    /** What the screen-lock check that is under way is for: showing the words, or making new ones. Kept here, so a rotation keeps it. */
    var askingForNew = false
        private set

    fun ask(newWords: Boolean) { askingForNew = newWords }

    /** The screen-lock check answered. */
    fun onAuth(ok: Boolean, failed: Boolean) {
        when {
            ok -> if (askingForNew) makeNew() else reveal()
            failed -> c.message(io.github.namanwtf.engram.R.string.backup_auth_failed)
        }
        askingForNew = false
    }

    fun hide() { _view.value = BackupView.Hidden }

    /** "I saved them": the Home card goes for good. */
    fun saved() { c.prefs.backupCardGone = true; c.changed() }
}
