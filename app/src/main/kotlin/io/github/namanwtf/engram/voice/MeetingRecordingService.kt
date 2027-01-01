package io.github.namanwtf.engram.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.namanwtf.engram.MainActivity
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.engram // Context.engram → EngramApp

/**
 * Keeps a meeting recording going while the screen is off and Engram is in the background (D451). The audio is still captured by the
 * app-scoped [VoiceNotes] recorder ([io.github.namanwtf.engram.EngramApp.meetings]); this service's only job is to hold a microphone
 * foreground service so Android neither mutes the microphone for a background app (Android 9+) nor kills the process, and to show the
 * ongoing notification with a Stop action that saves the meeting. It is started when a meeting recording begins and stopped the moment it
 * ends (see [VoiceNotes.onRecordingActive]); it owns no recorder and reads nothing from the memory, so it is safe while Engram is locked.
 *
 * It adds no network of any kind: Engram has no INTERNET permission and this service makes no connection.
 */
class MeetingRecordingService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // the Stop button on the notification: save what was recorded, then let the service go
            runCatching { engram.meetings.stopAndSave() }
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        // do not recreate the service by itself if the process is killed: the recording it was keeping alive is gone with it
        return START_NOT_STICKY
    }

    private fun startInForeground() {
        ensureChannel(this)
        val notification = buildNotification(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    companion object {
        const val CHANNEL = "meeting_recording"
        private const val NOTIF_ID = 4451
        private const val ACTION_STOP = "io.github.namanwtf.engram.voice.STOP_MEETING"

        /** Starts the foreground service. Called while Engram is in the foreground (the person tapped Start recording), so it is allowed. */
        fun start(context: Context) {
            val intent = Intent(context, MeetingRecordingService::class.java)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        /** Stops the foreground service and takes its notification down. Safe to call when it is not running. */
        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, MeetingRecordingService::class.java)) }
        }

        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL) != null) return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.meeting_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    description = context.getString(R.string.meeting_channel_desc)
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                },
            )
        }

        private fun buildNotification(context: Context): Notification {
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val stop = PendingIntent.getService(
                context,
                1,
                Intent(context, MeetingRecordingService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_tile_record)
                .setContentTitle(context.getString(R.string.meeting_recording))
                .setContentText(context.getString(R.string.meeting_notification_text))
                .setContentIntent(open)
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .addAction(0, context.getString(R.string.meeting_stop), stop)
                .build()
        }
    }
}
