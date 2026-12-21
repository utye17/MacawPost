package jp.utye.macawpost.upload

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import jp.utye.macawpost.data.calculateOverallProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class UploadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var serviceJob: Job? = null
    private val serviceItemIds = mutableSetOf<String>()
    private lateinit var uploadManager: UploadManager
    private lateinit var notificationManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        uploadManager = UploadManager.getInstance(this)
        notificationManager = getSystemService(NotificationManager::class.java)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val initialState = uploadManager.state.value
        initialState.items
            .filter { it.status == UploadStatus.WAITING || it.status == UploadStatus.UPLOADING }
            .forEach { serviceItemIds.add(it.id) }
        startForeground(NOTIFICATION_ID, buildProgressNotification(initialState))
        if (serviceJob?.isActive != true) {
            serviceJob = serviceScope.launch {
                val updates = launch {
                    uploadManager.state.collect { state ->
                        notificationManager.notify(NOTIFICATION_ID, buildProgressNotification(state))
                    }
                }
                uploadManager.startProcessing().join()
                updates.cancel()
                val finalState = uploadManager.state.value
                val batchState = finalState.copy(items = finalState.items.filter { it.id in serviceItemIds })
                notificationManager.notify(NOTIFICATION_ID, buildCompletionNotification(batchState))
                ServiceCompat.stopForeground(this@UploadService, ServiceCompat.STOP_FOREGROUND_DETACH)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "アップロード",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
    }

    private fun buildProgressNotification(state: UploadState): Notification {
        val currentIndex = state.items.indexOfFirst { it.status == UploadStatus.UPLOADING }
        val current = state.items.getOrNull(currentIndex)
        val percent = current?.sizeBytes?.takeIf { it > 0L }?.let {
            (calculateOverallProgress(current.bytesSent, it) * 100).toInt()
        } ?: 0
        val title = if (current != null) {
            "送信中: ${currentIndex + 1}/${state.items.size} 件目 ${current.displayName}"
        } else {
            "アップロードを準備しています"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(title)
            .setContentText(if (current == null) "送信を開始しています" else "$percent%")
            .setProgress(100, percent, current?.sizeBytes == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun buildCompletionNotification(state: UploadState): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("送信が終了しました")
            .setContentText(
                "送信済み ${state.completedCount} 件、失敗 ${state.failedCount} 件、" +
                    "Wi-Fi待ち ${state.items.count { it.status == UploadStatus.WIFI_WAITING }} 件",
            )
            .setAutoCancel(true)
            .build()

    companion object {
        private const val CHANNEL_ID = "macawpost_upload"
        private const val NOTIFICATION_ID = 2401

        fun createIntent(context: Context): Intent = Intent(context, UploadService::class.java)
    }
}
