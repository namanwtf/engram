package io.github.namanwtf.engram

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.export.ExportFormat
import io.github.namanwtf.engram.core.export.Exporter
import io.github.namanwtf.engram.core.export.Restorer
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.vault.Vault
import io.github.namanwtf.engram.vault.VaultState
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random

/** Export and restore on the phone's own pieces: SQLCipher, the encrypted file store, the Keystore wrap and the recovery wrap. */
@RunWith(AndroidJUnit4::class)
class ExportInstrumentedTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(ctx.cacheDir, "test.engram")

    @Before fun setUp() { Vault(ctx).destroy(); file.delete() }

    @After fun tearDown() { Vault(ctx).destroy(); file.delete() }

    @Test fun exportFromOneVaultRestoresIntoANewOneThatOpensWithTheSamePhrase() {
        val photo = Random(5).nextBytes(150_000)
        val a = Vault(ctx)
        a.create()
        val phrase = a.backupWords()!! // kept sealed in the vault since D100
        a.mirrorConsents()
        val s = a.session!!
        s.store.consents.set(CaptureSource.SCREENSHOT.wire, true)
        val id = (s.store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.PHOTO, "receipt from the chemist", createdAt = 1_000L,
            attachments = listOf(NewAttachment("image", "image/jpeg", photo)))) as CaptureResult.Stored).itemId

        assertNull("another phrase does not key an export of this vault", a.exportRootFor(Recovery.toPhrase(Recovery.newEntropy())))
        val root = checkNotNull(a.exportRootFor(phrase)) { "the vault's own phrase keys its export" }
        val summary = file.outputStream().use { Exporter(s.store).export(root, it) }
        file.inputStream().buffered().use { Exporter.verify(it, root, summary.exportId) }
        root.fill(0)
        assertFalse("no clear text in the file", String(file.readBytes(), Charsets.ISO_8859_1).contains("chemist"))
        a.destroy()

        val b = Vault(ctx)
        assertEquals(VaultState.UNINITIALIZED, b.state.value)
        file.inputStream().buffered().use { input ->
            val header = ExportFormat.readHeader(input)
            val key = header.unlock(phrase)
            b.createForRestore(Recovery.fromPhrase(phrase)!!)
            Restorer(b.session!!.store).restore(header, key, input)
        }
        b.mirrorConsents()
        b.endRestore()
        assertFalse("a restore switches the share sheet off too", AppPrefs(ctx).sourceOn(CaptureSource.SHARE.wire, true))
        val store = b.session!!.store
        val item = store.getItem(id)!!
        assertEquals("receipt from the chemist", item.text)
        assertArrayEquals(photo, store.readAttachment(item.attachments.single().id))
        assertFalse("a restore never switches a source on", store.consents.isEnabled(CaptureSource.SCREENSHOT.wire))
        assertFalse(AppPrefs(ctx).sourceOn(CaptureSource.SCREENSHOT.wire, true))
        assertTrue(store.search.search("chemist").any { it.item.id == id })

        // the export's phrase is the restored vault's phrase
        b.lock()
        assertTrue(b.recover(phrase))
        assertEquals(VaultState.UNLOCKED, b.state.value)
        b.lock()
    }
}
