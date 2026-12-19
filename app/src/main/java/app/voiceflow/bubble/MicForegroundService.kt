package app.voiceflow.bubble

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import app.voiceflow.R
import app.voiceflow.VoiceFlowApp
import app.voiceflow.ui.MainActivity

/**
 * Runs only while the bubble is listening. Android requires a visible
 * foreground service before an app that isn't on screen may use the mic.
 */
class MicForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, VoiceFlowApp.MIC_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.mic_notification_title))
            .setContentText(getString(R.string.mic_notification_text))
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        val ok = try {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            true
        } catch (e: Exception) {
            stopSelf()
            false
        }
        onReady?.invoke(ok)
        onReady = null
        return START_NOT_STICKY
    }

    companion object {
        private const val NOTIFICATION_ID = 42

        @Volatile
        private var onReady: ((Boolean) -> Unit)? = null

        /** [ready] gets true once the service is in the foreground, false if Android refused. */
        fun start(context: Context, ready: (Boolean) -> Unit) {
            onReady = ready
            try {
                context.startForegroundService(Intent(context, MicForegroundService::class.java))
            } catch (e: Exception) {
                onReady = null
                ready(false)
            }
        }

        fun stop(context: Context) {
            onReady = null
            context.stopService(Intent(context, MicForegroundService::class.java))
        }
    }
}
