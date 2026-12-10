package io.github.victorbonnet.enclos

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

/**
 * What keeps voice mode running with the screen off or the app behind
 * another: a foreground service of type `microphone`, with an ongoing
 * notification that says voice mode is on and has a Stop action. It holds
 * no audio itself ([VoiceSession] does): it is the process's leave to keep
 * the microphone open, which Android gives only to such a service, started
 * while the app is on screen, as a tap on the voice button is.
 */
class VoiceService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = java.lang.ref.WeakReference(this)
    }

    override fun onDestroy() {
        if (running?.get() === this) running = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            // The notification's Stop: voice mode ends, which ends this service.
            onStop?.invoke()
            finish()
            return START_NOT_STICKY
        }
        // Always, and first: a service started as a foreground one must become one, even to stop at once.
        val notification = notification(intent?.getStringExtra(EXTRA_AGENT))
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(NOTIFICATION, notification)
        } catch (e: Exception) {
            // Not allowed now (the app is not on screen, or the microphone was refused): voice mode ends.
            android.util.Log.w("enclos", "voice mode could not stay on: ${e.javaClass.simpleName}")
            onStop?.invoke()
            finish()
            return START_NOT_STICKY
        }
        // Voice mode ended while this was starting, or the system started it again on its own.
        if (onStop == null) finish()
        return START_NOT_STICKY
    }

    private fun finish() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(agent: String?): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(
            NotificationChannel(CHANNEL, "Voice mode", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while voice mode is on, with Stop"
            },
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 0, Intent(this, VoiceService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // On the lock screen, when the person's system setting hides sensitive content: not which agent.
        val public = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Voice mode is on")
            .build()
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Voice mode is on")
            .setContentText(if (agent != null) "Talking with $agent. The microphone is open." else "The microphone is open.")
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_notification), "Stop", stop).build())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return builder.build()
    }

    companion object {
        private const val STOP = "io.github.victorbonnet.enclos.VOICE_STOP"
        private const val EXTRA_AGENT = "agent"
        private const val CHANNEL = "voice"
        private const val NOTIFICATION = 0x766f6963

        /** What Stop does while voice mode is on; none when it is off. */
        @Volatile private var onStop: (() -> Unit)? = null
        /** The service while it runs, to end it from [stop]; weakly, as Android owns it. */
        private var running: java.lang.ref.WeakReference<VoiceService>? = null

        /**
         * Starts the service for a voice conversation with [agent] (its name, shown in the
         * notification); [stop] is what its Stop action does. Whether Android let it start: it
         * does only while the app is on screen.
         */
        fun start(context: Context, agent: String, stop: () -> Unit): Boolean {
            onStop = stop
            return try {
                context.startForegroundService(Intent(context, VoiceService::class.java).putExtra(EXTRA_AGENT, agent))
                true
            } catch (e: Exception) {
                onStop = null
                false
            }
        }

        /** Voice mode ended: the service and its notification go. One still starting stops once it has started. */
        fun stop() {
            onStop = null
            running?.get()?.finish()
        }
    }
}
