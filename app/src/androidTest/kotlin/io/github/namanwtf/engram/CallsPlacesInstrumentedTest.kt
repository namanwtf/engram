package io.github.namanwtf.engram

import android.Manifest
import android.database.MatrixCursor
import android.provider.CallLog
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.capture.CallLogColumns
import io.github.namanwtf.engram.capture.CallLogRows
import io.github.namanwtf.engram.capture.CallLogSource
import io.github.namanwtf.engram.capture.FixBuffer
import io.github.namanwtf.engram.capture.PlacesSource
import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.places.Fix
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Calls and places on a real device: the provider's columns, a read through the store, and the sealed buffer of location fixes. */
@RunWith(AndroidJUnit4::class)
class CallsPlacesInstrumentedTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as EngramApp

    @Before fun setUp() { app.vault.destroy(); app.vault.create() }
    @After fun tearDown() { FixBuffer.clear(ctx); app.vault.destroy() }

    @Test fun theProviderColumnsMapToRows() {
        val c = MatrixCursor(CallLogColumns.PROJECTION)
        val allowed = CallLog.Calls.PRESENTATION_ALLOWED
        c.addRow(arrayOf<Any?>(7L, "+91 98765 43210", "Asha", CallLog.Calls.INCOMING_TYPE, 1_800_000_000_000L, 240L, allowed))
        c.addRow(arrayOf<Any?>(8L, null, null, CallLog.Calls.MISSED_TYPE, 1_800_000_100_000L, null, CallLog.Calls.PRESENTATION_RESTRICTED))
        c.addRow(arrayOf<Any?>(9L, "1", "x", CallLog.Calls.OUTGOING_TYPE, 1_800_000_200_000L, 1L, allowed))
        val rows = CallLogColumns.rows(c, limit = 2)
        assertEquals(
            listOf(
                CallLogRow(7, "+91 98765 43210", "Asha", 1, 1_800_000_000_000L, 240, CallRules.PRESENTATION_ALLOWED),
                CallLogRow(8, "", null, 3, 1_800_000_100_000L, 0, CallRules.PRESENTATION_RESTRICTED),
            ),
            rows,
        )
        // Android's numbers for the call types are the ones the rules know
        assertEquals(CallRules.TYPE_INCOMING, CallLog.Calls.INCOMING_TYPE)
        assertEquals(CallRules.TYPE_MISSED, CallLog.Calls.MISSED_TYPE)
        assertEquals(CallRules.TYPE_BLOCKED, CallLog.Calls.BLOCKED_TYPE)
        // and so are its numbers for a withheld or unknown number
        assertEquals(CallRules.PRESENTATION_ALLOWED, CallLog.Calls.PRESENTATION_ALLOWED)
        assertEquals(CallRules.PRESENTATION_RESTRICTED, CallLog.Calls.PRESENTATION_RESTRICTED)
        assertEquals(CallRules.PRESENTATION_UNKNOWN, CallLog.Calls.PRESENTATION_UNKNOWN)
        assertEquals(CallRules.PRESENTATION_PAYPHONE, CallLog.Calls.PRESENTATION_PAYPHONE)
    }

    @Test fun aReadKeepsCallsOnlyWhileTheSourceIsOn() {
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.READ_CALL_LOG)
        val now = System.currentTimeMillis()
        val fake = CallLogRows { from, afterId, _, _ ->
            listOf(CallLogRow(1, "+91 98765 43210", "Asha", CallRules.TYPE_MISSED, now - 60_000, 0)).filter { it.date >= from || (afterId != null && it.id > afterId) }
        }
        val store = app.vault.session!!.store
        assertNull(CallLogSource.readNow(ctx, fake)) // off by default: nothing is read
        synchronized(store.lock) { store.consents.set(CaptureSource.CALL_LOG.wire, true) }
        assertEquals(1, CallLogSource.readNow(ctx, fake))
        assertEquals(0, CallLogSource.readNow(ctx, fake))
        val items = synchronized(store.lock) { store.itemsPage(10, 0, null, null, Sensitivity.entries.toSet()) }
        assertEquals(ItemKind.CALL, items.single().kind)
        val cursor = synchronized(store.lock) { store.local.callCursor() }
        assertEquals(now - 60_000, cursor.date)
        assertEquals(1L, cursor.lastId)
    }

    @Test fun fixesAreSealedAndGoOnceTheStayIsKept() {
        val store = app.vault.session!!.store
        synchronized(store.lock) { store.consents.set(CaptureSource.PLACES.wire, true) }
        val t0 = System.currentTimeMillis() - 3 * 3_600_000L
        for (i in 0 until 12) assertTrue(FixBuffer.add(ctx, Fix(t0 + i * 10 * 60_000L, 12.9716, 77.5946, 30.0)))
        val dir = File(ctx.filesDir, "places")
        val bytes = dir.listFiles()!!.map { it.readBytes() }
        assertEquals(12, bytes.size)
        // nothing on disk opens without the memory: no plain coordinates or times
        assertTrue(bytes.none { b -> FixBuffer.decode(b) != null })
        // not flushed: the stay is still open, kept in the memory as a short summary, and the fixes are gone from the buffer
        assertEquals(0, PlacesSource.processNow(ctx))
        assertEquals(0, FixBuffer.count(ctx))
        assertNotNull(synchronized(store.lock) { store.local.detectorState().open })
        // flushed (the source is paused or switched off): the open stay ends at its last fix and is kept
        assertEquals(1, PlacesSource.processNow(ctx, flush = true))
        val stays = synchronized(store.lock) { store.local.between(t0 - 1, System.currentTimeMillis()) }
        assertEquals(1, stays.size)
        assertEquals(ItemKind.STAY, stays.single().kind)
    }

    @Test fun forgettingPlacesClearsTheBuffer() {
        val store = app.vault.session!!.store
        synchronized(store.lock) { store.consents.set(CaptureSource.PLACES.wire, true) }
        FixBuffer.add(ctx, Fix(System.currentTimeMillis(), 12.97, 77.59, 30.0))
        app.vault.purgeInbox(CaptureSource.PLACES)
        assertEquals(0, FixBuffer.count(ctx))
        assertFalse(File(ctx.filesDir, "places").listFiles().orEmpty().any { it.name.endsWith(".fix") })
    }
}
