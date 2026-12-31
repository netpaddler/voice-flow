package app.voiceflow

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class VoiceFlowApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            MIC_CHANNEL_ID,
            getString(R.string.mic_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply { setShowBadge(false) }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val MIC_CHANNEL_ID = "listening"
    }
}
