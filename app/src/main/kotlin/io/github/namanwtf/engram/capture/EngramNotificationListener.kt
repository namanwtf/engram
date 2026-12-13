package io.github.namanwtf.engram.capture

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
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
        if (!applicationContext.engram.prefs.sourceOn(CaptureSource.NOTIFICATION.wire, false)) { connected = false; runCatching { requestUnbind() }; return }
        connected = true
    }

    override fun onListenerDisconnected() {
        connected = false
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // a work profile or a private space is another Android user: look at nothing of its notifications
        if (sbn.user != Process.myUserHandle()) return
        val prefs = applicationContext.engram.prefs
        // Android hands every app's notifications to a listener: look at nothing but the package name of one that is not on the list
        val pkg = sbn.packageName
        if (!prefs.sourceOn(CaptureSource.NOTIFICATION.wire, false) || !prefs.sourceOn("notification:$pkg", false)) return
        val posted = try { NotificationAccess.read(sbn) } catch (_: Exception) { return }
        val app = applicationContext
        // decided and saved on one thread, in the order Android posted them, so a repeat is only skipped once the first one is saved
        worker.execute {
            val decision = NotificationRules.decide(
                posted, app.packageName,
                sourceOn = prefs.sourceOn(CaptureSource.NOTIFICATION.wire, false),
                appAllowed = { prefs.sourceOn("notification:$it", false) },
                dedupe = dedupe,
            )
            if (decision is NotificationDecision.Keep) {
                val outcome = runCatching { Capturer.submit(app, decision.capture) }.getOrNull()
                if (outcome == Capturer.Outcome.Saved) dedupe.record(decision.key, decision.fingerprint)
            }
        }
    }

    companion object {
        /**
         * Android has the listener connected in this process now (D122). In memory only: a process that Android started afresh has not
         * seen the listener yet, so the health report gives it a moment ([NotificationAccess.listenerSignal]).
         */
        @Volatile var connected: Boolean = false
            private set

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
    fun setListening(context: Context, on: Boolean, rebind: Boolean = false) {
        val pm = context.packageManager
        val wanted = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        val changed = pm.getComponentEnabledSetting(component(context)) != wanted
        if (changed) pm.setComponentEnabledSetting(component(context), wanted, PackageManager.DONT_KILL_APP)
        // asks Android to bind again only when something changed: the component was just enabled, or the source was just switched on
        // (the listener stepped away while it was off)
        if (on && (changed || rebind) && granted(context)) runCatching { NotificationListenerService.requestRebind(component(context)) }
        if (!on) EngramNotificationListener.dedupe.clear()
    }

    /**
     * What the health report needs to know about the listener (D122): connected or not, and whether access is granted with the component
     * on (otherwise "not connected" is expected). For the first [GRACE_MS] of this process "not connected" is not believed: Android binds
     * the listener a little after it starts a process. Null while the notification source is off.
     */
    fun listenerSignal(context: Context): io.github.namanwtf.engram.core.health.ListenerSignal? {
        if (!context.engram.prefs.sourceOn(CaptureSource.NOTIFICATION.wire, false)) return null
        val enabled = runCatching { context.packageManager.getComponentEnabledSetting(component(context)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED }.getOrDefault(false)
        val young = android.os.SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() < GRACE_MS
        return io.github.namanwtf.engram.core.health.ListenerSignal(connected = EngramNotificationListener.connected || young, accessGranted = granted(context) && enabled)
    }

    /** "Reconnect": asks Android to bind the listener again (only does something while access is granted and the source is on). */
    fun reconnect(context: Context) {
        if (!context.engram.prefs.sourceOn(CaptureSource.NOTIFICATION.wire, false)) return
        runCatching { setListening(context, true) }
        if (granted(context)) runCatching { NotificationListenerService.requestRebind(component(context)) }
    }

    private const val GRACE_MS = 20_000L

    /** The page where the person allows access: Engram's own entry on Android 11 and newer, the list before. */
    fun settingsIntents(context: Context): List<Intent> = buildList {
        if (Build.VERSION.SDK_INT >= 30) {
            add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(context).flattenToString()))
        }
        add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    /** True where Android may block this access as a "restricted setting"; see [NotificationRules.restrictedSettingsPossible]. */
    fun restrictedSettingsPossible(context: Context): Boolean =
        NotificationRules.restrictedSettingsPossible(Build.VERSION.SDK_INT, if (Build.VERSION.SDK_INT >= 33) packageSource(context) else null)

    @androidx.annotation.RequiresApi(33)
    private fun packageSource(context: Context): Int? =
        runCatching { context.packageManager.getInstallSourceInfo(context.packageName).packageSource }.getOrNull()

    /** Reads only what [NotificationRules] uses: title, text, big text, app, time and the flags that decide whether it is kept. */
    fun read(sbn: StatusBarNotification): PostedNotification {
        val n = sbn.notification
        val extras = n.extras
        val template = extras.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)
        val style = if (template.endsWith("MessagingStyle")) runCatching { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) }.getOrNull() else null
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
            groupConversation = style?.isGroupConversation ?: extras.getBoolean(NotificationCompat.EXTRA_IS_GROUP_CONVERSATION, false),
            lastSender = style?.messages?.lastOrNull()?.person?.name?.toString(),
            ownProfile = sbn.user == Process.myUserHandle(),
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
