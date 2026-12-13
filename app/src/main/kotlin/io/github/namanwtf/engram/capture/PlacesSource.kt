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
import androidx.core.content.ContextCompat
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.places.Fix
import io.github.namanwtf.engram.core.places.StayConfig
import io.github.namanwtf.engram.core.places.StayDetector
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.engram
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.Executors

/**
 * The fixes of the stay that is still open (D141), each sealed to the memory's inbox key in a file of its own, so they can be written
 * while Engram is locked and read only once it is open. File names are random: nothing on disk says when or where. The buffer is
 * rewritten after every run of the detector with only the fixes it still needs, so a fix does not outlive its stay; it is capped, and
 * forgetting places (or everything, or deleting the vault) clears it.
 */
object FixBuffer {
    const val MAX_FILES = 3_000
    private const val DIR = "places"
    private const val SUFFIX = ".fix"

    private fun dir(context: Context) = File(context.filesDir, DIR).apply { mkdirs() }

    fun encode(f: Fix): ByteArray = ByteArrayOutputStream(32).also { bo -> DataOutputStream(bo).use { it.writeLong(f.t); it.writeDouble(f.lat); it.writeDouble(f.lon); it.writeDouble(f.accuracyM) } }.toByteArray()

    fun decode(b: ByteArray): Fix? = runCatching {
        if (b.size != 32) return null
        DataInputStream(ByteArrayInputStream(b)).use { Fix(it.readLong(), it.readDouble(), it.readDouble(), it.readDouble()) }
    }.getOrNull()

    /** Adds one fix (works while locked). The oldest files go first when the buffer is full. */
    @Synchronized fun add(context: Context, f: Fix): Boolean {
        val sealed = context.engram.vault.sealForMemory(encode(f)) ?: return false
        val d = dir(context)
        val files = d.listFiles { x -> x.name.endsWith(SUFFIX) }.orEmpty()
        if (files.size >= MAX_FILES) files.sortedBy { it.lastModified() }.take(files.size - MAX_FILES + 1).forEach { it.delete() }
        val target = File(d, Ids.new(System.currentTimeMillis()) + Ids.new(f.t).takeLast(6) + SUFFIX)
        val tmp = File(d, target.name + ".tmp")
        return runCatching { tmp.writeBytes(sealed); tmp.renameTo(target) }.getOrDefault(false).also { if (!it) tmp.delete() }
    }

    /** Every fix that opens, with its file; [open] comes from the unlocked vault. */
    @Synchronized fun readAll(context: Context, open: (ByteArray) -> ByteArray?): List<Pair<File, Fix>> =
        dir(context).listFiles { x -> x.name.endsWith(SUFFIX) }.orEmpty().mapNotNull { f -> runCatching { open(f.readBytes())?.let(::decode)?.let { f to it } }.getOrNull() }

    /** Keeps exactly [keep] of [read]: every other file read goes (and so does a file that did not open). */
    @Synchronized fun retain(context: Context, read: List<Pair<File, Fix>>, keep: Collection<Fix>) {
        val wanted = keep.toHashSet()
        val readFiles = read.map { it.first }.toSet()
        for ((file, fix) in read) if (fix !in wanted) file.delete()
        dir(context).listFiles { x -> x.name.endsWith(SUFFIX) && x !in readFiles && x.lastModified() < System.currentTimeMillis() - 60_000 }.orEmpty().forEach { it.delete() }
    }

    /** "Delete this hour or day" (D144): the fixes in it go too. */
    @Synchronized fun dropBetween(context: Context, open: (ByteArray) -> ByteArray?, from: Long, to: Long) {
        for ((file, fix) in readAll(context, open)) if (fix.t in from until to) file.delete()
    }

    @Synchronized fun clear(context: Context) { File(context.filesDir, DIR).listFiles()?.forEach { it.delete() } }

    fun count(context: Context): Int = dir(context).listFiles { x -> x.name.endsWith(SUFFIX) }?.size ?: 0
}

/**
 * Places (D141): stays, not tracks. Android's passive location (fixes other apps asked for, at no cost) and one low-power request with a
 * long interval and a large minimum distance are delivered to [PlaceFixReceiver] by a PendingIntent: no service, no wake lock, no
 * polling, no Play services. Fixes go to [FixBuffer]; whenever the memory is open the detector turns them into stays, which are captured
 * like everything else (`places` consent), and the buffer keeps only the open stay.
 */
object PlacesSource {
    const val INTERVAL_MS = 15 * 60_000L
    const val MIN_DISTANCE_M = 150f
    private const val REQ_PASSIVE = 4_220
    private const val REQ_LOW_POWER = 4_221
    const val ACTION = "io.github.namanwtf.engram.action.PLACE_FIX"
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "engram-places").apply { isDaemon = true } }
    private val lock = Any()

    private fun has(context: Context, p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    fun hasPrecise(context: Context) = has(context, Manifest.permission.ACCESS_FINE_LOCATION)
    fun hasForeground(context: Context) = hasPrecise(context) || has(context, Manifest.permission.ACCESS_COARSE_LOCATION)
    /** Below Android 10 there is no separate background location permission. */
    fun hasBackground(context: Context) = hasForeground(context) && (Build.VERSION.SDK_INT < 29 || has(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    fun hasAccess(context: Context) = hasBackground(context)

    fun config(context: Context): StayConfig = if (hasPrecise(context)) StayConfig.PRECISE else StayConfig.COARSE

    private fun intent(context: Context, code: Int): PendingIntent {
        val i = Intent(context, PlaceFixReceiver::class.java).setAction(ACTION)
        // Android adds the location to the intent: it must be mutable (it is explicit, to Engram's own receiver that is not exported)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(context, code, i, flags)
    }

    /** Starts or stops the location requests so they follow the copied switch and the access (called with every change, at unlock and at boot). */
    @SuppressLint("MissingPermission")
    fun arm(context: Context) {
        val on = AppPrefs(context).sourceOn(CaptureSource.PLACES.wire, false)
        if (!on || !hasAccess(context)) { disarm(context); return }
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        runCatching { lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 0L, 0f, intent(context, REQ_PASSIVE)) }
        val low = intent(context, REQ_LOW_POWER)
        runCatching {
            val providers = lm.allProviders
            if (Build.VERSION.SDK_INT >= 31 && LocationManager.FUSED_PROVIDER in providers) {
                val req = LocationRequest.Builder(INTERVAL_MS).setQuality(LocationRequest.QUALITY_LOW_POWER)
                    .setMinUpdateDistanceMeters(MIN_DISTANCE_M).setMinUpdateIntervalMillis(INTERVAL_MS / 2).build()
                lm.requestLocationUpdates(LocationManager.FUSED_PROVIDER, req, low)
            } else if (LocationManager.NETWORK_PROVIDER in providers) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, INTERVAL_MS, MIN_DISTANCE_M, low)
            } // no low-power provider on this phone: the passive fixes alone
        }
    }

    fun disarm(context: Context) {
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        runCatching { lm.removeUpdates(intent(context, REQ_PASSIVE)) }
        runCatching { lm.removeUpdates(intent(context, REQ_LOW_POWER)) }
    }

    /** One fix from Android, kept unless the source is off or paused. */
    fun accept(context: Context, loc: Location): Boolean {
        val prefs = AppPrefs(context)
        if (!prefs.sourceOn(CaptureSource.PLACES.wire, false)) return false
        val t = loc.time.takeIf { it > 0 } ?: System.currentTimeMillis()
        if (SourcePauses(context).pausedAt(CaptureSource.PLACES.wire, t)) return false
        val acc = if (loc.hasAccuracy()) loc.accuracy.toDouble() else UNKNOWN_ACCURACY
        return FixBuffer.add(context, Fix(t, loc.latitude, loc.longitude, acc))
    }

    /** The last fix any app got, which costs nothing: taken at unlock so a long stay without movement still has a recent fix. */
    @SuppressLint("MissingPermission")
    fun takeLastKnown(context: Context) {
        if (!hasAccess(context)) return
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        val loc = runCatching { lm.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER) }.getOrNull() ?: return
        if (System.currentTimeMillis() - loc.time < 30 * 60_000L) accept(context, loc)
    }

    /**
     * Runs the detector over the buffered fixes and captures the stays that ended (the memory must be open; locked, nothing happens and
     * the fixes wait). [flush]: the source is being paused or switched off, so the open stay ends at its last fix and the buffer is
     * emptied. Returns how many stays were kept, or null when the memory is locked.
     */
    fun processNow(context: Context, flush: Boolean = false): Int? = synchronized(lock) {
        val app = context.engram
        val s = app.vault.session ?: return null
        val detector = StayDetector(config(context))
        app.vault.withSealedOpener { open ->
            val read = FixBuffer.readAll(context, open)
            val r = detector.run(read.map { it.second }, System.currentTimeMillis(), flush)
            var kept = 0
            for (stay in r.stays) {
                val res = runCatching { s.store.capture(s.store.local.capture(stay)) }.getOrNull()
                if (res is CaptureResult.Stored && res.change != CaptureResult.Change.UNCHANGED) kept++
            }
            FixBuffer.retain(context, read, if (flush) emptyList() else r.keep)
            kept
        }
    }

    fun processAsync(context: Context, flush: Boolean = false, done: (Int?) -> Unit = {}) {
        val app = context.applicationContext
        worker.execute { done(runCatching { processNow(app, flush) }.getOrNull()) }
    }

    /** "Delete this hour / day" of places: the stays in the memory and the fixes still waiting. */
    fun dropFixes(context: Context, from: Long, to: Long) {
        context.engram.vault.withSealedOpener { open -> FixBuffer.dropBetween(context, open, from, to) }
    }

    /** Accuracy given to a fix that has none: worse than every limit, so the detector drops it. */
    private const val UNKNOWN_ACCURACY = 1_000_000.0
}

/**
 * Receives the location fixes of [PlacesSource]'s requests. Not exported: only Android's location service reaches it, through Engram's
 * own PendingIntent. It writes the fix to the sealed buffer (fast, works while locked) and, when the memory is open, runs the detector.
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
        var any = false
        for (l in locs) any = PlacesSource.accept(context, l) || any
        if (any && context.engram.vault.session != null) PlacesSource.processAsync(context)
    }
}
