package io.github.namanwtf.engram.setup

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import io.github.namanwtf.engram.EngramApp
import io.github.namanwtf.engram.LockTiming
import io.github.namanwtf.engram.core.setup.Maker
import io.github.namanwtf.engram.core.setup.MakerPage
import io.github.namanwtf.engram.core.setup.MakerPageKind
import io.github.namanwtf.engram.core.setup.MakerSettings

/**
 * The system and maker screens "Keep Engram running" opens (D121, D123), each tried safely: an intent is resolved before it is started, a
 * failure to start is caught, and the fallback is Engram's own App info page, which every Android has. Nothing here changes a setting by
 * itself: every screen is the person's to change.
 */
object SystemScreens {
    /** This phone's maker in the table, or null for a phone whose maker adds no limits Engram knows of. */
    val maker: Maker? by lazy { runCatching { MakerSettings.forDevice(Build.MANUFACTURER, Build.BRAND) }.getOrNull() }

    /** True when Android does not put Engram under battery optimisation (Doze still applies to every app). Null when it cannot say. */
    fun ignoringBatteryOptimizations(context: Context): Boolean? =
        runCatching { context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) }.getOrNull()

    /**
     * Android's own question "Let app always run in background?" for Engram (needs REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, D121). When the
     * phone has no such dialog, its list of optimised apps opens instead, and then App info.
     */
    @SuppressLint("BatteryLife") // the reason is decision D121: an app that keeps what the phone shows must not be stopped while it waits
    fun requestIgnoreBatteryOptimizations(context: Context): Boolean =
        start(context, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + context.packageName))) || openBatteryList(context)

    /** Android's list of apps and their battery optimisation, where the person picks Engram and "Don't optimise". */
    fun openBatteryList(context: Context): Boolean = start(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) || openAppInfo(context)

    /**
     * The maker's own page of [kind] (app launch, or battery), the first one of the table that resolves and starts; when none does, App
     * info. Returns true when the maker's page opened.
     */
    fun openMakerPage(context: Context, kind: MakerPageKind, maker: Maker? = this.maker): Boolean {
        val tried = HashSet<MakerPage>()
        while (true) {
            val page = MakerSettings.resolve(maker, kind) { it !in tried && resolves(context, intentFor(context, it)) } ?: break
            tried += page
            if (start(context, intentFor(context, page))) return true
        }
        openAppInfo(context)
        return false
    }

    /** Whether this phone has a page of [kind] in the table (resolved, not started). */
    fun hasMakerPage(context: Context, kind: MakerPageKind, maker: Maker? = this.maker): Boolean =
        MakerSettings.resolve(maker, kind) { resolves(context, intentFor(context, it)) } != null

    /** The settings of Engram's notifications (Android 8+), else App info. */
    fun openNotificationSettings(context: Context): Boolean =
        start(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) || openAppInfo(context)

    /** Where a screen lock is set: the security settings, else the phone's settings. */
    fun openScreenLockSettings(context: Context): Boolean =
        start(context, Intent(Settings.ACTION_SECURITY_SETTINGS)) || start(context, Intent(Settings.ACTION_SETTINGS))

    fun openAppInfo(context: Context): Boolean =
        start(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) ||
            start(context, Intent(Settings.ACTION_SETTINGS))

    fun hasScreenLock(context: Context): Boolean =
        runCatching { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure }.getOrNull() ?: false

    private fun intentFor(context: Context, page: MakerPage): Intent {
        val label = runCatching { context.applicationInfo.loadLabel(context.packageManager).toString() }.getOrDefault("Engram")
        return Intent().setComponent(ComponentName(page.packageName, page.className)).apply {
            page.extrasFor(context.packageName, label).forEach { (k, v) -> putExtra(k, v) }
        }
    }

    /** The package manager knows an exported activity for [intent] (Android 11+: only for packages in the manifest's queries). */
    private fun resolves(context: Context, intent: Intent): Boolean {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0L))
        else @Suppress("DEPRECATION") pm.resolveActivity(intent, 0)
        return info?.activityInfo?.exported == true
    }

    /** A settings page was opened and Engram has not come back to the front since. */
    @Volatile private var away = false

    /**
     * Starts a system or maker screen. It is a screen Engram opens itself, so leaving for it gets the lock's grace (D95), as the photo
     * picker does (five minutes here: a maker's app-launch dialogs take time); the grace ends when Engram is back in front ([returned]) or the screen could not be opened.
     */
    private fun start(context: Context, intent: Intent): Boolean {
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val app = context.applicationContext as? EngramApp
        app?.allowSystemScreen(LockTiming.SETTINGS_PAGE_GRACE_MS)
        val ok = try { context.startActivity(intent); true } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false } catch (_: IllegalArgumentException) { false }
        if (ok) away = true else if (!away) app?.systemScreenClosed()
        return ok
    }

    /** Engram is in front again after a screen of [start]: from now on leaving counts as leaving again. */
    fun returned(context: Context) {
        if (!away) return
        away = false
        (context.applicationContext as? EngramApp)?.systemScreenClosed()
    }
}
