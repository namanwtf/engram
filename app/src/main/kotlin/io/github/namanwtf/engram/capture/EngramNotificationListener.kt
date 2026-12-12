package io.github.namanwtf.engram.capture

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.engram
import java.util.concurrent.Executors

/**
 * Keeps notifications from the apps the person picked. Android calls it; it never asks Android for anything on its own (no timer, no
 * polling, no reading of notifications that were already on screen when it connected). The work of a callback (sealing the capture
 * into the inbox) runs on one background thread. The rules of what is kept are in [NotificationRules].
 *
 * The component is disabled in the manifest and enabled only while the source is on, so Android does not even bind it before that.
 */
class EngramNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        // access can outlive the switch (it is granted in Android's settings): when the source is off, step away at once
        if (!applicationContext.engram.prefs.sourceOn(CaptureSource.NOTIFICATION.wire, false)) runCatching { requestUnbind() }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val prefs = applicationContext.engram.prefs
        // Android hands every app's notifications to a listener: look at nothing but the package name of one that is not on the list
        val pkg = sbn.packageName
        if (!prefs.sourceOn(CaptureSource.NOTIFICATION.wire, false) || !prefs.sourceOn("notification:$pkg", false)) return
        val posted = try { NotificationAccess.read(sbn) } catch (_: Exception) { return }
        val decision = NotificationRules.decide(
            posted, packageName,
            sourceOn = prefs.sourceOn(CaptureSource.NOTIFICATION.wire, false),
            appAllowed = { prefs.sourceOn("notification:$it", false) },
            dedupe = dedupe,
        )
        if (decision !is NotificationDecision.Keep) return
        val app = applicationContext
        worker.execute { runCatching { Capturer.submit(app, decision.capture) } }
    }

    companion object {
        /** Survives a re-bind of the service within the same process. Holds hashes only. */
        val dedupe = NotificationDedupe()
        private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "engram-notifications").apply { isDaemon = true } }
    }
}

/** Notification access: whether it is granted, the settings page that grants it, and what Android's restricted settings may block. */
object NotificationAccess {
    fun component(context: Context) = ComponentName(context, EngramNotificationListener::class.java)

    fun granted(context: Context): Boolean = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    /**
     * Enables or disables the listener component. Disabled, Android does not bind it even when access is granted, so switching the source
     * off really stops it. Only changes the setting when it differs, so an unlock does not make Android re-bind for nothing.
     */
    fun setListening(context: Context, on: Boolean) {
        val pm = context.packageManager
        val wanted = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        if (pm.getComponentEnabledSetting(component(context)) != wanted) pm.setComponentEnabledSetting(component(context), wanted, PackageManager.DONT_KILL_APP)
        if (on && granted(context)) runCatching { NotificationListenerService.requestRebind(component(context)) }
        if (!on) EngramNotificationListener.dedupe.clear()
    }

    /** The page where the person allows access: Engram's own entry on Android 11 and newer, the list before. */
    fun settingsIntents(context: Context): List<Intent> = buildList {
        if (Build.VERSION.SDK_INT >= 30) {
            add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(context).flattenToString()))
        }
        add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    /**
     * True where Android may block this access as a "restricted setting": Android 13 and newer, for an app that was not installed by an
     * app store (sideloaded from a file or a browser). On a store install, or below Android 13, a refusal is just a refusal.
     */
    fun restrictedSettingsPossible(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        return !installedByStore(context)
    }

    private val KNOWN_STORES = setOf("com.android.vending", "org.fdroid.fdroid", "org.fdroid.basic", "com.aurora.store", "dev.imranr.obtainium", "com.machiav3lli.fdroid")

    @androidx.annotation.RequiresApi(33)
    private fun installedByStore(context: Context): Boolean = try {
        val info = context.packageManager.getInstallSourceInfo(context.packageName)
        info.packageSource == PackageInstaller.PACKAGE_SOURCE_STORE ||
            info.installingPackageName in KNOWN_STORES
    } catch (_: Exception) { false }

    /** Reads only what [NotificationRules] uses: title, text, big text, app, time and the flags that decide whether it is kept. */
    fun read(sbn: StatusBarNotification): PostedNotification {
        val n = sbn.notification
        val extras = n.extras
        val template = extras.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)
        return PostedNotification(
            key = sbn.key,
            pkg = sbn.packageName,
            postTime = sbn.postTime,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = text?.toString(),
            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            ongoing = sbn.isOngoing || n.flags and Notification.FLAG_ONGOING_EVENT != 0,
            foregroundService = n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
            groupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            media = n.category == Notification.CATEGORY_TRANSPORT || extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
                template.endsWith("MediaStyle") || template.endsWith("MediaCustomViewStyle"),
            secret = n.visibility == Notification.VISIBILITY_SECRET,
            redacted = looksRedacted(text),
            messaging = n.category == Notification.CATEGORY_MESSAGE || template.endsWith("MessagingStyle"),
            conversation = n.shortcutId,
        )
    }

    /**
     * Android 15 and newer hide the content of notifications it finds sensitive (one-time codes) from listeners like this one and put a
     * placeholder sentence in its place. There is no public flag for that, so the text is compared with Android's own placeholder (looked
     * up in the system resources by name) and its English wording. Not verified on a phone yet; see docs/threat-model.md.
     */
    private fun looksRedacted(text: CharSequence?): Boolean {
        if (Build.VERSION.SDK_INT < 35 || text.isNullOrBlank()) return false
        val t = text.toString().trim()
        return placeholders.any { it.equals(t, ignoreCase = true) }
    }

    private val placeholders: List<String> by lazy {
        val sys = Resources.getSystem()
        val found = listOf("redacted_notification_message", "redacted_otp_notification_message").mapNotNull { name ->
            @Suppress("DiscouragedApi") val id = sys.getIdentifier(name, "string", "android")
            if (id == 0) null else runCatching { sys.getString(id) }.getOrNull()
        }
        found + "Sensitive notification content hidden"
    }
}
