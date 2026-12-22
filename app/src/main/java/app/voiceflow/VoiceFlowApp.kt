package app.voiceflow

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import app.voiceflow.speech.ModelManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class VoiceFlowApp : Application() {
    /** Outlives screens, so model downloads keep going when the user leaves settings. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val models by lazy { ModelManager(this, appScope) }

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
