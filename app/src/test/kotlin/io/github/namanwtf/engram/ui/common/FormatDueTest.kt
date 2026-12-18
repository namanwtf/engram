package io.github.namanwtf.engram.ui.common

import android.app.Application
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A due that names a day only reads as the day (D315), never "00:00"; a timed one keeps its time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class FormatDueTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val before = Format.clock
    private val beforeLocale = Locale.getDefault()

    @Before fun setUp() {
        Locale.setDefault(Locale.UK)
        Format.clock = Clock.fixed(ZonedDateTime.of(2026, 12, 12, 10, 0, 0, 0, zone).toInstant(), zone)
    }

    @After fun tearDown() { Format.clock = before; Locale.setDefault(beforeLocale) }

    private fun at(d: Int, h: Int = 0) = ZonedDateTime.of(2026, 12, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun aDayOnlyDueIsTheDay() {
        val r = RuntimeEnvironment.getApplication().resources
        assertEquals("Fri, 18 Dec", Format.due(r, at(18), dayOnly = true))
        assertFalse("00:00" in Format.dueFull(at(18), dayOnly = true), Format.dueFull(at(18), dayOnly = true))
        assertEquals("18 Dec 2026", Format.dueFull(at(18), dayOnly = true))
    }

    @Test fun aTimedDueKeepsItsTime() {
        val r = RuntimeEnvironment.getApplication().resources
        assertEquals("Fri, 18 Dec, " + Format.time(at(18, 9)), Format.due(r, at(18, 9), dayOnly = false))
        assertEquals("18 Dec 2026, " + Format.time(at(18, 9)), Format.dueFull(at(18, 9), dayOnly = false))
    }
}
