package io.github.namanwtf.engram.core.models

import java.io.InputStream

/**
 * Installs pinned model files that ship inside the app, so a feature works on a fresh phone with nothing to download or import (D449).
 * The English text reader is seeded this way: its detector, Latin recogniser and dictionary ride along in the APK's assets and are put
 * in place on first run. Nothing is seeded for a script whose files are not bundled (the person imports those, as before).
 *
 * Each file goes through the ordinary staged import ([ModelInventory.stage] then [ModelInventory.activate]): the same size-and-hash
 * check against the pin compiled into the app, so a corrupt or wrong asset is refused rather than trusted. A pinned file needs no
 * confirmation, so the install is silent. Pure file IO and hashing (a second or two for the recogniser): call it off the main thread.
 */
object BundledSeed {
    /**
     * Seeds any of [ids] that are not already installed and usable, reading each id's bundled bytes from [open] (which returns null when
     * the build did not carry that file — e.g. a local build made without the models). Skips an id that is already [ModelStatus.Ready],
     * one the bundle does not carry, and one whose spec has no pin (only a pinned file is trusted without the person checking its hash).
     * Returns the ids it newly installed, so the caller can arm the work that was waiting on them.
     */
    fun seed(inventory: ModelInventory, catalog: ModelCatalog, ids: List<String>, open: (id: String) -> InputStream?): List<String> {
        val installed = ArrayList<String>()
        for (id in ids) {
            val spec = catalog[id] ?: continue
            if (!spec.pinned) continue
            if (inventory.status(id) is ModelStatus.Ready) continue
            val staged = (open(id) ?: continue).use { inventory.stage(id, it) }
            if (staged is StageResult.Ready && inventory.activate(staged.staged) is ActivateResult.Installed) installed += id
        }
        return installed
    }
}
