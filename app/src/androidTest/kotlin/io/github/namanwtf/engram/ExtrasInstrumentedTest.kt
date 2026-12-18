package io.github.namanwtf.engram

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.export.ExportFormat
import io.github.namanwtf.engram.core.export.Exporter
import io.github.namanwtf.engram.core.export.Restorer
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.extras.ExtrasMigration
import io.github.namanwtf.engram.vault.Vault
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The extras decided once for a memory (D302), on the phone's own store and preferences, and after a restore from an export. */
@RunWith(AndroidJUnit4::class)
class ExtrasInstrumentedTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(ctx.cacheDir, "extras.engram")

    @Before fun setUp() { Vault(ctx).destroy(); file.delete() }

    @After fun tearDown() { Vault(ctx).destroy(); file.delete() }

    private fun extraRows(store: MemoryStore) = store.audit.list().filter { it.action == ExtrasMigration.AUDIT_ACTION }

    @Test fun theFirstOpeningDecidesBothOnceAndASecondRunChangesNothing() {
        val v = Vault(ctx)
        v.create() // opening runs the migration
        val store = v.session!!.store
        val prefs = AppPrefs(ctx)
        assertTrue(prefs.extrasDecided)
        assertEquals(false, prefs.extraBriefs)
        assertFalse(prefs.extraMatters)
        assertFalse("the store is told What matters is off", store.matters.enabled)
        val rows = extraRows(store)
        assertEquals(listOf("briefs=off;was=unused", "matters=off;was=unused"), rows.map { it.detail }.sorted())
        assertTrue(rows.all { it.actor == "engram" })

        ExtrasMigration.run(ctx, store)
        assertEquals("no second decision", rows, extraRows(store))
        assertEquals(false, prefs.extraBriefs)
        assertFalse(prefs.extraMatters)
        assertFalse(store.matters.enabled)
    }

    @Test fun whatMattersInUseStaysOnAndTheStoreIsTold() {
        val v = Vault(ctx)
        v.create()
        val store = v.session!!.store
        val prefs = AppPrefs(ctx)
        assertNotNull(store.matters.addGoal("Run a half marathon"))
        prefs.extrasDecided = false // as a memory from before the extras, opened for the first time by this version
        val before = extraRows(store).size

        ExtrasMigration.run(ctx, store)
        assertTrue(prefs.extraMatters)
        assertEquals(false, prefs.extraBriefs)
        assertTrue(store.matters.enabled)
        val rows = extraRows(store)
        assertEquals(before + 2, rows.size)
        assertTrue(rows.any { it.detail == "matters=on;was=used" })

        ExtrasMigration.run(ctx, store)
        assertEquals(rows, extraRows(store))
        assertTrue(store.matters.enabled)
    }

    @Test fun aRestoreFromAnExportTurnsWhatMattersBackOnWhenItWasInUse() {
        val a = Vault(ctx)
        a.create()
        val phrase = a.backupWords()!!
        AppPrefs(ctx).extraMatters = true
        assertNotNull(a.session!!.store.matters.addGoal("Learn the sitar"))
        val root = checkNotNull(a.exportRootFor(phrase))
        file.outputStream().use { Exporter(a.session!!.store).export(root, it) }
        root.fill(0)
        a.destroy()

        val b = restore(phrase)
        val store = b.session!!.store
        assertFalse("decided off while the new memory was empty", store.matters.enabled)
        assertTrue(ExtrasMigration.afterRestore(ctx, store))
        assertTrue(AppPrefs(ctx).extraMatters)
        assertTrue(store.matters.enabled)
        assertEquals("matters=on;was=used", extraRows(store).first().detail)
        assertFalse("only once", ExtrasMigration.afterRestore(ctx, store))
        b.endRestore()
    }

    @Test fun aRestoreOfAMemoryThatNeverUsedWhatMattersLeavesItOff() {
        val a = Vault(ctx)
        a.create()
        val phrase = a.backupWords()!!
        val root = checkNotNull(a.exportRootFor(phrase))
        file.outputStream().use { Exporter(a.session!!.store).export(root, it) }
        root.fill(0)
        a.destroy()

        val b = restore(phrase)
        val store = b.session!!.store
        val rows = extraRows(store)
        assertFalse(ExtrasMigration.afterRestore(ctx, store))
        assertFalse(AppPrefs(ctx).extraMatters)
        assertFalse(store.matters.enabled)
        assertEquals(rows, extraRows(store))
        b.endRestore()
    }

    private fun restore(phrase: String): Vault {
        val b = Vault(ctx)
        file.inputStream().buffered().use { input ->
            val header = ExportFormat.readHeader(input)
            val key = header.unlock(phrase)
            b.createForRestore(Recovery.fromPhrase(phrase)!!)
            Restorer(b.session!!.store).restore(header, key, input)
        }
        return b
    }
}
