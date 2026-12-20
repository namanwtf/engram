package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.WordsOnScreen
import io.github.namanwtf.engram.core.vault.NotEnoughSpaceException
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
    /**
     * Engram does not hold this memory's words: it was made by 0.1.0, which did not keep them (or the kept copy no longer matches). The
     * person may still have them written down: they can type them to keep them, or make new ones.
     */
    data object None : BackupView
    /** Typing the words of a memory made by 0.1.0, to keep them. [wrong]: the last words typed are not this memory's. */
    data class Typing(val wrong: Boolean = false, val checking: Boolean = false) : BackupView
    /** "Make new words" was tapped: the old words stop working, so the person confirms first. */
    data object ConfirmNew : BackupView
    data object Failed : BackupView
}

/**
 * Settings > Backup (D100): the backup words, read from inside the open memory after a fresh check of the screen lock, shown until the
 * screen is left. They live in this object's memory only while shown (never in saved state) and are dropped on [hide] and at lock.
 * While they are shown, [WordsOnScreen] records it, so the screenshot watcher never files a picture of them.
 */
class BackupModel(private val c: AppController, private val scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis) {
    private val _view = MutableStateFlow<BackupView>(BackupView.Hidden)
    val view: StateFlow<BackupView> = _view

    private fun show(phrase: String) {
        WordsOnScreen.shown(c.prefs, now()) // before they are drawn
        _view.value = BackupView.Shown(phrase.split(' ').filter { it.isNotEmpty() })
    }

    /** The screen-lock check passed (or the phone has none, D20): read the words. */
    fun reveal() {
        if (_view.value is BackupView.Loading) return
        _view.value = BackupView.Loading
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { c.vault.backupWords() } }
            r.fold({ p -> if (p == null) _view.value = BackupView.None else show(p) }, { _view.value = BackupView.Failed })
        }
    }

    /** New words for this memory (after the confirmation and a check). The old words, if any, stop working. */
    fun makeNew() {
        _view.value = BackupView.Loading
        scope.launch {
            // a new set: the card is back until saved. Before the change, so that a change cut off by a crash (finished at the next
            // unlock, D139) still brings the card back: the new words are then only in Settings > Backup words
            c.prefs.backupCardGone = false; c.prefs.backupCardSnoozedUntil = 0
            val r = withContext(Dispatchers.IO) { runCatching { c.vault.newBackupWords() }.also { if (it.isSuccess) c.app.backups.newWordsMade() } }
            // locked meanwhile (the screen went off): the words are not put on screen; Settings > Backup words shows them later
            r.fold({ p -> if (c.vault.state.value == io.github.namanwtf.engram.vault.VaultState.UNLOCKED) show(p) else _view.value = BackupView.None }, { _view.value = BackupView.Failed })
            if (r.exceptionOrNull() is NotEnoughSpaceException) c.message(R.string.backup_new_no_space)
            c.changed()
        }
    }

    /** "Make new words": the warning first. */
    fun askMakeNew() { if (_view.value == BackupView.None || _view.value is BackupView.Typing) _view.value = BackupView.ConfirmNew }

    /** The warning was read and confirmed: the screen-lock check comes next ([ask] with true, then [onAuth]). */
    fun confirmedNew() { if (_view.value == BackupView.ConfirmNew) _view.value = BackupView.Loading }

    fun cancelMakeNew() { if (_view.value == BackupView.ConfirmNew) _view.value = BackupView.None }

    /** "Type your words to keep them" (a memory made by 0.1.0). */
    fun startTyping() { if (_view.value == BackupView.None) _view.value = BackupView.Typing() }

    fun cancelTyping() { if (_view.value is BackupView.Typing) _view.value = BackupView.None }

    /**
     * Keeps the typed words when they are this memory's (checked against its recovery copy, as for an export). Nothing is shown: the
     * person has them in front of them. The card on Memory goes, since they have the words.
     */
    fun keepTyped(phrase: String) {
        val v = _view.value as? BackupView.Typing ?: return
        if (v.checking) return
        _view.value = v.copy(checking = true)
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { c.vault.keepBackupWords(phrase) } }
            when (r.getOrNull()) {
                true -> { _view.value = BackupView.Hidden; c.prefs.backupCardGone = true; c.changed(); c.message(R.string.backup_kept) }
                false -> _view.value = BackupView.Typing(wrong = true)
                null -> _view.value = BackupView.Failed
            }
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
            failed -> { c.message(R.string.backup_auth_failed); if (askingForNew) _view.value = BackupView.None }
            askingForNew -> _view.value = BackupView.None // backed out of the check: nothing was made
        }
        askingForNew = false
    }

    /** The words are still on screen: the record for the screenshot watcher is renewed (the screen calls this every minute). */
    fun stillShown() { if (_view.value is BackupView.Shown) WordsOnScreen.shown(c.prefs, now()) }

    /** "Hide words", "I saved them", or the app is paused (Android may take the recents picture next): the words go. */
    fun hide() {
        if (_view.value !is BackupView.Shown) return
        WordsOnScreen.hidden(c.prefs, now())
        _view.value = BackupView.Hidden
    }

    /** Leaving the screen: everything goes back to the start, the words first. */
    fun leave() {
        if (_view.value is BackupView.Shown) WordsOnScreen.hidden(c.prefs, now())
        _view.value = BackupView.Hidden
    }

    /** "I saved them": the card on Memory goes for good. */
    fun saved() { c.prefs.backupCardGone = true; c.changed() }
}
