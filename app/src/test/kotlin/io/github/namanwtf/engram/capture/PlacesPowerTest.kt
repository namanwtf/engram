package io.github.namanwtf.engram.capture

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.core.model.CaptureSource
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What Places really asks Android for (D433), on Robolectric's LocationManager: the passive request is one fix in 5 minutes; a GPS
 * try is one fix that ends after a minute and is written down, so bursts of unlocks, returns and rough fixes begin one try; at most 12
 * a day; [PlacesSource.arm] keeps a try still searching, removes an older one, and removes GPS when it is switched off; and nothing
 * ever asks the network or fused provider. A plain Application: no memory is open, so no fix is written (a last-known fix older than
 * 30 minutes is not taken, and the receiver's write fails where it is caught), which leaves the GPS decisions alone under test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PlacesPowerTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val lm: LocationManager get() = app.getSystemService(LocationManager::class.java)
    private val prefs get() = app.getSharedPreferences("engram_prefs", Context.MODE_PRIVATE)
    private val minute = 60_000L

    private fun requests(provider: String) = shadowOf(lm).getLocationRequests(provider)
    private fun gps() = requests(LocationManager.GPS_PROVIDER)
    private fun tries() = prefs.getInt("places_gps_count", 0)

    private fun fix(provider: String, ageMs: Long, accuracyM: Float) = Location(provider).apply {
        time = System.currentTimeMillis() - ageMs
        accuracy = accuracyM
        latitude = 12.97
        longitude = 77.59
    }

    @Before fun placesOnWithGps() {
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        )
        AppPrefs(app).setSourceOn(CaptureSource.PLACES.wire, true)
        prefs.edit(commit = true) { putBoolean("places_gps", true) }
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
    }

    @After fun neverTheNetworkOrFusedProvider() {
        assertTrue(requests(LocationManager.NETWORK_PROVIDER).isEmpty(), "a network location request")
        assertTrue(requests(LocationManager.FUSED_PROVIDER).isEmpty(), "a fused location request")
    }

    @Test fun thePassiveRequestIsOneFixInFiveMinutesAndArmStartsNoGps() {
        PlacesSource.arm(app)
        val passive = requests(LocationManager.PASSIVE_PROVIDER)
        assertEquals(1, passive.size)
        // Android keeps a passive request's interval as "passive"; the throttle is its shortest interval
        assertEquals(5 * minute, passive[0].minUpdateIntervalMillis)
        assertTrue(gps().isEmpty(), "arm begins no GPS on Android 12+")
        assertEquals(0, tries())
    }

    @Test fun aTryIsOneGpsFixThatEndsAfterAMinuteAndIsWrittenDown() {
        assertTrue(PlacesSource.tryGps(app, fixAt = null, accuracyM = null))
        val r = gps().single()
        assertEquals(1, r.maxUpdates)
        assertEquals(minute, r.durationMillis)
        assertEquals(1, tries())
        assertTrue(prefs.getLong("places_gps_last", 0) > 0)
    }

    @Test fun aFreshPreciseFixBeginsNoTry() {
        assertFalse(PlacesSource.tryGps(app, System.currentTimeMillis(), 8.0))
        assertTrue(gps().isEmpty())
        assertEquals(0, tries())
    }

    @Test fun withGpsOffOrWithoutPreciseLocationNoTryBegins() {
        prefs.edit(commit = true) { putBoolean("places_gps", false) }
        assertFalse(PlacesSource.tryGps(app, null, null))
        prefs.edit(commit = true) { putBoolean("places_gps", true) }
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertFalse(PlacesSource.tryGps(app, null, null))
        assertTrue(gps().isEmpty())
    }

    @Test fun burstsOfRoughFixesUnlocksAndDeliveriesBeginOneTry() {
        var began = 0
        repeat(50) { if (PlacesSource.tryGps(app, System.currentTimeMillis(), 800.0)) began++ }
        shadowOf(lm).setLastKnownLocation(LocationManager.PASSIVE_PROVIDER, fix(LocationManager.NETWORK_PROVIDER, 31 * minute, 40f))
        repeat(20) { PlacesSource.takeLastKnown(app) }
        repeat(20) {
            val rough = fix(LocationManager.NETWORK_PROVIDER, 0, 800f)
            PlaceFixReceiver().onReceive(app, Intent(PlacesSource.ACTION).putExtra(LocationManager.KEY_LOCATION_CHANGED, rough))
        }
        val drained = CountDownLatch(1)
        PlacesSource.execute { drained.countDown() } // the receiver works on one worker thread: this runs after its 20 deliveries
        assertTrue(drained.await(10, TimeUnit.SECONDS))
        assertEquals(1, began)
        assertEquals(1, tries())
        assertEquals(1, gps().size)
    }

    @Test fun aLastKnownFixOlderThanHalfAnHourBeginsATryAndADeliveredRoughFixToo() {
        shadowOf(lm).setLastKnownLocation(LocationManager.PASSIVE_PROVIDER, fix(LocationManager.NETWORK_PROVIDER, 31 * minute, 10f))
        PlacesSource.takeLastKnown(app)
        assertEquals(1, tries())
        // half an hour later a rough fix arrives through the receiver
        val earlier = System.currentTimeMillis() - 30 * minute
        prefs.edit(commit = true) { putLong("places_gps_last", earlier) }
        val rough = fix(LocationManager.NETWORK_PROVIDER, 0, 800f)
        PlaceFixReceiver().onReceive(app, Intent(PlacesSource.ACTION).putExtra(LocationManager.KEY_LOCATION_CHANGED, rough))
        val drained = CountDownLatch(1)
        PlacesSource.execute { drained.countDown() }
        assertTrue(drained.await(10, TimeUnit.SECONDS))
        assertTrue(prefs.getLong("places_gps_last", 0) > earlier, "a second try began")
    }

    @Test fun twelveTriesADayAtMost() {
        val now = System.currentTimeMillis()
        prefs.edit(commit = true) {
            putLong("places_gps_last", now - 31 * minute); putLong("places_gps_day", PlacesSource.dayOf(now)); putInt("places_gps_count", 12)
        }
        assertFalse(PlacesSource.tryGps(app, null, null))
        prefs.edit(commit = true) { putInt("places_gps_count", 11) }
        assertTrue(PlacesSource.tryGps(app, null, null))
        assertEquals(12, tries())
        assertFalse(PlacesSource.tryGps(app, null, null))
    }

    @Test fun armKeepsATryStillSearchingAndRemovesAnOlderOne() {
        assertTrue(PlacesSource.tryGps(app, null, null))
        PlacesSource.arm(app)
        assertEquals(1, gps().size, "a try that began just now is kept")
        // a minute and a second later the try (or an older Engram's standing request under the same PendingIntent) is a leftover
        prefs.edit(commit = true) { putLong("places_gps_last", System.currentTimeMillis() - minute - 1_000) }
        PlacesSource.arm(app)
        assertTrue(gps().isEmpty(), "the leftover is removed")
    }

    @Test fun switchingGpsOffRemovesTheGpsRequest() {
        assertTrue(PlacesSource.tryGps(app, null, null))
        prefs.edit(commit = true) { putBoolean("places_gps", false) }
        PlacesSource.arm(app)
        assertTrue(gps().isEmpty())
        assertEquals(1, requests(LocationManager.PASSIVE_PROVIDER).size, "the passive request stays")
    }
}
