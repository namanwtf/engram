package io.github.namanwtf.engram.capture

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.places.Fix
import io.github.namanwtf.engram.core.places.StayConfig
import io.github.namanwtf.engram.engram
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * The location fixes that came while the memory could not take them (D141), each sealed to the memory's inbox key in a file of its own,
 * so they can be written while Engram is locked and read only once it is open. File names are random bytes: nothing in a name says
 * when or where. Each run of the detector reads every file and deletes it (the open stay is kept as a summary in the memory, not as
 * fixes), so the buffer holds only the fixes since the memory was last open. It is capped: when full it drops every other fix in the
 * middle, never the first (which may be where a stay began) nor the newest. Forgetting places (or everything, or deleting the vault)
 * clears it.
 */
object FixBuffer {
    const val MAX_FILES = 1_500
    private const val DIR = "places"
    private const val SUFFIX = ".fix"
    private val random = SecureRandom()

    private fun dir(context: Context) = File(context.filesDir, DIR).apply { mkdirs() }

    private fun files(context: Context): List<File> = dir(context).listFiles { x -> x.name.endsWith(SUFFIX) }.orEmpty().toList()

    fun encode(f: Fix): ByteArray = ByteArrayOutputStream(32).also { bo -> DataOutputStream(bo).use { it.writeLong(f.t); it.writeDouble(f.lat); it.writeDouble(f.lon); it.writeDouble(f.accuracyM) } }.toByteArray()

    fun decode(b: ByteArray): Fix? = runCatching {
        if (b.size != 32) return null
        DataInputStream(ByteArrayInputStream(b)).use { Fix(it.readLong(), it.readDouble(), it.readDouble(), it.readDouble()) }
    }.getOrNull()

    /** 16 random bytes, hex: a file name that says nothing. */
    fun randomName(): String = ByteArray(16).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** Which files to drop when [count] files are there and one more comes: every other one of the middle, never the first or the last. */
    fun thin(count: Int): List<Int> = if (count < MAX_FILES) emptyList() else (1 until count - 1 step 2).toList()

    /** Adds one fix (works while locked). */
    @Synchronized fun add(context: Context, f: Fix): Boolean {
        val sealed = context.engram.vault.sealForMemory(encode(f)) ?: return false
        val d = dir(context)
        val all = files(context)
        if (all.size >= MAX_FILES) {
            val sorted = all.sortedBy { it.lastModified() }
            for (i in thin(sorted.size)) sorted[i].delete()
        }
        val target = File(d, randomName() + SUFFIX)
        val tmp = File(d, target.name + ".tmp")
        return runCatching { tmp.writeBytes(sealed); tmp.renameTo(target) }.getOrDefault(false).also { if (!it) tmp.delete() }
    }

    /** Every fix that opens, with its file; [open] comes from the unlocked vault. */
    @Synchronized fun readAll(context: Context, open: (ByteArray) -> ByteArray?): List<Pair<File, Fix>> =
        files(context).mapNotNull { f -> runCatching { open(f.readBytes())?.let(::decode)?.let { f to it } }.getOrNull() }

    /** After a run: the files it read go, and so does any file older than a minute that did not open. */
    @Synchronized fun drop(context: Context, read: List<Pair<File, Fix>>) {
        val readFiles = read.map { it.first }.toSet()
        for (f in readFiles) f.delete()
        files(context).filter { it !in readFiles && it.lastModified() < System.currentTimeMillis() - 60_000 }.forEach { it.delete() }
    }

    @Synchronized fun clear(context: Context) { File(context.filesDir, DIR).listFiles()?.forEach { it.delete() } }

    fun count(context: Context): Int = files(context).size

    /** The buffered fix files, for a change of the memory's key (D139), which seals them again to the new inbox key under this lock. */
    fun sealedFiles(context: Context): List<File> = files(context)
}

/**
 * Places (D141, D433): stays, not tracks, and never through a network location service. By default only Android's passive fixes: the
 * ones other apps asked for, with no request of Engram's own, so places where no app asked for a fix are missed. With "Use GPS now and
 * then" switched on, also one GPS fix now and then (the satellite receiver only: offline), each over within a minute, at most every
 * 30 minutes and [GPS_DAY_MAX] times a day ([shouldTryGps]); never a standing GPS request, which cycled the receiver every 15 to 30
 * minutes all day, and found nothing indoors after a minute of searching each time (D433). Never the network or fused provider, which
 * on many phones send Wi-Fi and cell scans to an online location service. Fixes come to [PlaceFixReceiver] by a PendingIntent (no
 * service, no wake lock, no alarm, no polling, no Play services), go to [FixBuffer] while the memory is locked, and are turned into
 * stays by the detector whenever it is open.
 */
object PlacesSource {
    /**
     * The passive request is throttled: at most one fix every 5 minutes, after a 30 m move (D433; it was one a minute). Each fix wakes
     * Engram, often starting its process, so a phone where another app asks for location all the time (navigation, a fitness app)
     * would otherwise wake it every minute. A stay lasts at least 10 minutes ([StayConfig.minStayMs]), and a silence means "did not move".
     */
    const val PASSIVE_INTERVAL_MS = 5 * 60_000L
    const val PASSIVE_MIN_DISTANCE_M = 30f
    /** One GPS try: the receiver searches at most this long, then the request ends by itself (Android 12+), fix or not. */
    const val GPS_TRY_MS = 60_000L
    /** Between two tries at least this long. */
    const val GPS_GAP_MS = 30 * 60_000L
    /** At most this many tries a day (a day in UTC). */
    const val GPS_DAY_MAX = 12
    /** A fix rougher than this (a cell tower's guess), or none newer than [GPS_FRESH_MS], is when a GPS try helps. */
    const val GPS_ROUGH_M = 100.0
    const val GPS_FRESH_MS = 30 * 60_000L
    /**
     * Android 8 to 11, which cannot end a request by itself after a minute: a standing GPS request once an hour (it was every 15 minutes).
     * Android's GPS sleeps between fixes and stops searching when none came within about a minute.
     */
    const val GPS_HOURLY_MS = 60 * 60_000L
    const val GPS_MIN_DISTANCE_M = 100f
    /** A fix this close to the last one kept, this soon after it, says nothing new: it is not written. */
    const val NEAR_M = 25.0
    const val NEAR_MS = 5 * 60_000L
    /** While the memory is open, the detector runs at most this often (each fix does not need its own run). */
    const val PROCESS_EVERY_MS = 2 * 60_000L
    private const val REQ_PASSIVE = 4_220
    private const val REQ_GPS = 4_221
    private const val PREF_GPS = "places_gps"
    // when the last GPS try began, and how many began that day: times and a count only, never where
    private const val PREF_GPS_LAST = "places_gps_last"
    private const val PREF_GPS_DAY = "places_gps_day"
    private const val PREF_GPS_COUNT = "places_gps_count"
    const val ACTION = "io.github.namanwtf.engram.action.PLACE_FIX"
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "engram-places").apply { isDaemon = true } }
    private val lock = Any()
    private val gpsLock = Any()
    private val lastKept = AtomicReference<Fix?>(null)
    private val lastRun = AtomicLong(0)

    private fun has(context: Context, p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    fun hasPrecise(context: Context) = has(context, Manifest.permission.ACCESS_FINE_LOCATION)
    fun hasForeground(context: Context) = hasPrecise(context) || has(context, Manifest.permission.ACCESS_COARSE_LOCATION)
    /** Below Android 10 there is no separate background location permission. */
    fun hasBackground(context: Context) = hasForeground(context) && (Build.VERSION.SDK_INT < 29 || has(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    fun hasAccess(context: Context) = hasBackground(context)

    fun config(context: Context): StayConfig = if (hasPrecise(context)) StayConfig.PRECISE else StayConfig.COARSE

    private fun prefs(context: Context) = context.getSharedPreferences("engram_prefs", Context.MODE_PRIVATE)

    /** "Use GPS now and then" (off by default): a GPS request of Engram's own, on top of the passive fixes. Needs precise location. */
    fun gpsOn(context: Context): Boolean = prefs(context).getBoolean(PREF_GPS, false)

    fun setGps(context: Context, on: Boolean) { prefs(context).edit { putBoolean(PREF_GPS, on) }; arm(context) }

    private fun intent(context: Context, code: Int): PendingIntent {
        val i = Intent(context, PlaceFixReceiver::class.java).setAction(ACTION)
        // Android adds the location to the intent: it must be mutable (it is explicit, to Engram's own receiver that is not exported)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(context, code, i, flags)
    }

    /**
     * Makes the location requests follow the copied switch, the access, the pause ([requests]) and the GPS choice. Called with every
     * change, when a pause is set or ended, when the memory opens, when Engram comes to the front, and at boot. Switched off, the buffer is cleared
     * after the requests are removed, so a fix that was on its way is not left behind.
     */
    @SuppressLint("MissingPermission")
    fun arm(context: Context) {
        val on = AppPrefs(context).sourceOn(CaptureSource.PLACES.wire, false)
        val want = wanted(context, on)
        if (!want.passive) {
            disarm(context)
            if (!on) FixBuffer.clear(context)
            return
        }
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        runCatching { lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, PASSIVE_INTERVAL_MS, PASSIVE_MIN_DISTANCE_M, intent(context, REQ_PASSIVE)) }
        val gps = intent(context, REQ_GPS)
        val standing = standingGpsMs(want.gps)
        when {
            standing != null -> if (hasGpsProvider(lm)) {
                runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, standing, GPS_MIN_DISTANCE_M, gps) }
            } else runCatching { lm.removeUpdates(gps) }
            // a try that began less than a minute ago ends by itself; anything else under this PendingIntent (the standing request
            // of an older Engram, every 15 minutes) is removed. Under the try's lock: a try requested on the receiver's thread but not
            // yet written down is not taken for a leftover.
            want.gps == Gps.TRIES -> synchronized(gpsLock) {
                if (!tryRunning(System.currentTimeMillis(), budget(context).lastTry)) runCatching { lm.removeUpdates(gps) }
            }
            else -> runCatching { lm.removeUpdates(gps) }
        }
    }

    private fun wanted(context: Context, on: Boolean = AppPrefs(context).sourceOn(CaptureSource.PLACES.wire, false)): Requests {
        val pauseEnd = SourcePauses(context).endAt(CaptureSource.PLACES.wire, System.currentTimeMillis())
        return requests(on, hasAccess(context), pauseEnd, gpsOn(context) && hasPrecise(context))
    }

    private fun hasGpsProvider(lm: LocationManager) = runCatching { LocationManager.GPS_PROVIDER in lm.allProviders }.getOrDefault(false)

    /** How Engram uses the GPS: not at all; one try now and then (Android 12+); a standing request once an hour (Android 8 to 11). */
    enum class Gps { OFF, TRIES, HOURLY }

    /** Which location requests Engram holds. */
    data class Requests(val passive: Boolean, val gps: Gps)

    /**
     * The requests for the switch [on], the [access], the pause that holds now (its end, [Long.MAX_VALUE] for "until I resume", null
     * for none) and whether GPS now and then is chosen ([gps], with precise location), on Android [sdk]. A timed pause keeps the
     * throttled passive request (its fixes are dropped where they arrive) so Places goes on by itself when the pause ends, with
     * nothing to wake Engram; only GPS, which costs battery, is stopped. "Until I resume" stops both.
     */
    fun requests(on: Boolean, access: Boolean, pauseEnd: Long?, gps: Boolean, sdk: Int = Build.VERSION.SDK_INT): Requests = when {
        !on || !access -> Requests(passive = false, gps = Gps.OFF)
        pauseEnd == Long.MAX_VALUE -> Requests(passive = false, gps = Gps.OFF)
        pauseEnd != null || !gps -> Requests(passive = true, gps = Gps.OFF)
        sdk >= 31 -> Requests(passive = true, gps = Gps.TRIES)
        else -> Requests(passive = true, gps = Gps.HOURLY)
    }

    /**
     * The interval of the standing GPS request for [gps], or null for none (Android 8 to 11 only: once an hour, D433). Re-armed with
     * every [arm], as before D433; on those versions Android may start a search again when the same request is made again.
     */
    fun standingGpsMs(gps: Gps): Long? = if (gps == Gps.HOURLY) GPS_HOURLY_MS else null

    /** Whether "Use GPS now and then" is the hourly standing request (Android 8 to 11) rather than tries: what the screen says. */
    fun gpsHourly(sdk: Int = Build.VERSION.SDK_INT): Boolean = requests(on = true, access = true, pauseEnd = null, gps = true, sdk = sdk).gps == Gps.HOURLY

    /** The GPS tries so far: when the last began, and on which day (UTC days since 1970) [count] of them began. */
    data class GpsBudget(val lastTry: Long = 0, val day: Long = -1, val count: Int = 0) {
        /** The budget after a try that begins at [now]. */
        fun spend(now: Long): GpsBudget = GpsBudget(now, dayOf(now), if (dayOf(now) == day) count + 1 else 1)
    }

    fun dayOf(t: Long): Long = Math.floorDiv(t, 86_400_000L)

    /** Whether a try that began at [lastTry] may still be searching at [now]. */
    fun tryRunning(now: Long, lastTry: Long): Boolean = lastTry in (now - GPS_TRY_MS + 1)..now

    /**
     * Whether a GPS fix would tell something: the newest fix Android has is missing, older than [GPS_FRESH_MS] or rougher than
     * [GPS_ROUGH_M]. [fixAt] and [accuracyM] are that fix's time and accuracy (null accuracy: unknown, as rough).
     */
    fun needsFix(now: Long, fixAt: Long?, accuracyM: Double?): Boolean =
        fixAt == null || now - fixAt >= GPS_FRESH_MS || accuracyM == null || accuracyM > GPS_ROUGH_M

    /**
     * Whether to begin a GPS try now (D433): only when GPS now and then holds ([want], so not while off, paused or without precise
     * location), a fix would tell something ([need]), the last try began at least [GPS_GAP_MS] ago, and fewer than [GPS_DAY_MAX]
     * began today. A clock set back (a last try "in the future") does not block tries for good.
     */
    fun shouldTryGps(want: Requests, need: Boolean, now: Long, budget: GpsBudget): Boolean {
        if (want.gps != Gps.TRIES || !need) return false
        if (budget.lastTry in (now - GPS_GAP_MS + 1)..now) return false
        return budget.day != dayOf(now) || budget.count < GPS_DAY_MAX
    }

    private fun budget(context: Context): GpsBudget = prefs(context).let {
        GpsBudget(it.getLong(PREF_GPS_LAST, 0L), it.getLong(PREF_GPS_DAY, -1L), it.getInt(PREF_GPS_COUNT, 0))
    }

    /**
     * One GPS fix if [shouldTryGps] says so: the request asks for a single fix and ends by itself after [GPS_TRY_MS], fix or not, so
     * the receiver never searches longer than a minute. [fixAt] and [accuracyM]: the newest fix there is (see [needsFix]). Called when
     * Engram comes to the front or the memory opens, and when a rough fix from another app arrives. Returns whether a try began.
     */
    @SuppressLint("MissingPermission")
    fun tryGps(context: Context, fixAt: Long?, accuracyM: Double?): Boolean = synchronized(gpsLock) {
        if (Build.VERSION.SDK_INT < 31) return false
        val now = System.currentTimeMillis()
        val budget = budget(context)
        if (!shouldTryGps(wanted(context), needsFix(now, fixAt, accuracyM), now, budget)) return false
        val lm = context.getSystemService(LocationManager::class.java) ?: return false
        if (!hasGpsProvider(lm)) return false
        val began = runCatching { requestOneGpsFix(lm, intent(context, REQ_GPS)); true }.getOrDefault(false)
        if (began) budget.spend(now).let { b -> prefs(context).edit { putLong(PREF_GPS_LAST, b.lastTry); putLong(PREF_GPS_DAY, b.day); putInt(PREF_GPS_COUNT, b.count) } }
        began
    }

    @RequiresApi(31)
    @SuppressLint("MissingPermission")
    private fun requestOneGpsFix(lm: LocationManager, pi: PendingIntent) {
        val request = LocationRequest.Builder(GPS_TRY_MS).setMaxUpdates(1).setDurationMillis(GPS_TRY_MS).build()
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, request, pi)
    }

    fun disarm(context: Context) {
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        runCatching { lm.removeUpdates(intent(context, REQ_PASSIVE)) }
        runCatching { lm.removeUpdates(intent(context, REQ_GPS)) }
    }

    /** Whether [f] says something [last] did not: far enough, or late enough. */
    fun isNew(f: Fix, last: Fix?): Boolean =
        last == null || f.t - last.t >= NEAR_MS || f.t < last.t || io.github.namanwtf.engram.core.places.Geo.distanceM(last.lat, last.lon, f.lat, f.lon) > NEAR_M

    /** One fix from Android, kept unless the source is off or paused, or it is next to the last one kept. */
    fun accept(context: Context, loc: Location): Boolean {
        val prefs = AppPrefs(context)
        if (!prefs.sourceOn(CaptureSource.PLACES.wire, false)) return false
        val t = loc.time.takeIf { it > 0 } ?: System.currentTimeMillis()
        if (SourcePauses(context).pausedAt(CaptureSource.PLACES.wire, t)) return false
        val acc = if (loc.hasAccuracy()) loc.accuracy.toDouble() else UNKNOWN_ACCURACY
        val f = Fix(t, loc.latitude, loc.longitude, acc)
        if (!isNew(f, lastKept.get())) return false
        return FixBuffer.add(context, f).also { if (it) lastKept.set(f) }
    }

    /**
     * The last fix any app got, which costs nothing: taken at unlock so a long stay without movement still has a recent fix. With GPS
     * now and then, a GPS try follows when that fix is missing, old or rough ([tryGps]).
     */
    @SuppressLint("MissingPermission")
    fun takeLastKnown(context: Context) {
        if (!hasAccess(context)) return
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        val loc = runCatching { lm.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER) }.getOrNull()
        if (loc != null && System.currentTimeMillis() - loc.time < 30 * 60_000L) accept(context, loc)
        runCatching { tryGps(context, loc?.time, loc?.takeIf { it.hasAccuracy() }?.accuracy?.toDouble()) }
    }

    /**
     * Runs the detector over the buffered fixes and the state kept in the memory, captures the stays that ended, keeps the new state
     * and deletes the fixes it read (the memory must be open; locked, nothing happens and the fixes wait). [flush]: the source is being
     * paused or switched off, so the open stay ends at its last fix. Returns how many stays were kept, or null when the memory is locked.
     */
    fun processNow(context: Context, flush: Boolean = false): Int? = synchronized(lock) {
        val app = context.engram
        val s = app.vault.session ?: return null
        lastRun.set(System.currentTimeMillis())
        app.vault.withSealedOpener { open ->
            val read = FixBuffer.readAll(context, open)
            val kept = s.store.local.takeFixes(read.map { it.second }, config(context), System.currentTimeMillis(), flush)
            FixBuffer.drop(context, read)
            kept
        }
    }

    fun processAsync(context: Context, flush: Boolean = false, done: (Int?) -> Unit = {}) {
        val app = context.applicationContext
        worker.execute { done(runCatching { processNow(app, flush) }.getOrNull()) }
    }

    /** After a fix: runs the detector if the memory is open and it did not run in the last [PROCESS_EVERY_MS]. */
    fun processSoon(context: Context) {
        if (context.engram.vault.session == null) return
        if (System.currentTimeMillis() - lastRun.get() < PROCESS_EVERY_MS) return
        runCatching { processNow(context) }
    }

    /** Work for the receiver, off the main thread. */
    fun execute(block: () -> Unit) = worker.execute(block)

    /** "Delete this hour / day" of places: the fixes still waiting in that time (the memory's part is done by the store). */
    fun dropFixes(context: Context, from: Long, to: Long) {
        val end = minOf(to, System.currentTimeMillis()) // never past now, as the store's cut: later fixes are new places
        context.engram.vault.withSealedOpener { open ->
            for ((file, fix) in FixBuffer.readAll(context, open)) if (fix.t < end) file.delete()
        }
        lastKept.set(null)
    }

    /** Accuracy given to a fix that has none: worse than every limit, so the detector drops it. */
    private const val UNKNOWN_ACCURACY = 1_000_000.0
}

/**
 * Receives the location fixes of [PlacesSource]'s requests. Not exported: only Android's location service reaches it, through Engram's
 * own PendingIntent. The work (sealing, writing, and the detector when the memory is open) runs on a worker thread while the broadcast
 * is kept alive with goAsync, never on the main thread.
 */
class PlaceFixReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PlacesSource.ACTION) return
        val locs = ArrayList<Location>()
        if (Build.VERSION.SDK_INT >= 31) {
            @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Location>(LocationManager.KEY_LOCATIONS)?.let { locs += it }
        }
        if (locs.isEmpty()) {
            @Suppress("DEPRECATION") (intent.getParcelableExtra<Location>(LocationManager.KEY_LOCATION_CHANGED))?.let { locs += it }
        }
        if (locs.isEmpty()) return
        val app = context.applicationContext
        val pending = goAsync()
        PlacesSource.execute {
            try {
                var any = false
                for (l in locs) any = runCatching { PlacesSource.accept(app, l) }.getOrDefault(false) || any
                if (any) PlacesSource.processSoon(app)
                // a rough fix from another app (a cell tower's guess): with GPS now and then, one GPS try may follow (D433)
                val newest = locs.maxBy { it.time }
                runCatching { PlacesSource.tryGps(app, newest.time.takeIf { it > 0 }, newest.takeIf { it.hasAccuracy() }?.accuracy?.toDouble()) }
            } finally { pending.finish() }
        }
    }
}
