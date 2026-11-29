package dev.cubewhy.freefilemanager.task

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.cubewhy.freefilemanager.MainActivity
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.archive.ArchivePasswordManager
import dev.cubewhy.freefilemanager.archive.ArchivePasswordPrompt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class FileOperationService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var notificationManager: NotificationManager
    private var collectorJob: Job? = null
    private var latestStartId: Int = 0
    private var lastNotifyTime = 0L

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId

        val currentState = FileTaskManager.taskState.value
        val showDetailed = !FileTaskManager.isAppInForeground.value || (currentState?.isHidden == true)
        promoteToForeground(
            state = currentState ?: ActiveTaskState(getString(R.string.task_running_in_bg)),
            showProgressBar = showDetailed
        )

        if (intent?.action == ACTION_CANCEL) {
            FileTaskManager.cancelCurrentTask()
            stopServiceSafely()
            return START_NOT_STICKY
        }

        if (currentState == null) {
            stopServiceSafely()
            return START_NOT_STICKY
        }

        if (collectorJob?.isActive != true) {
            collectorJob = serviceScope.launch {
                combine(
                    FileTaskManager.taskState,
                    FileTaskManager.isAppInForeground,
                    FileTaskManager.pendingConflict,
                    ArchivePasswordManager.pendingPrompt
                ) { state, foreground, conflict, pwdPrompt ->
                    listOf(state, foreground, conflict, pwdPrompt)
                }.collect { values ->
                    val state = values[0] as ActiveTaskState?
                    val foreground = values[1] as Boolean
                    val conflict = values[2] as ConflictPrompt?
                    val pwdPrompt = values[3] as ArchivePasswordPrompt?

                    if (state == null) {
                        stopServiceSafely()
                        return@collect
                    }
                    if (pwdPrompt != null) {
                        notificationManager.notify(
                            NOTIFICATION_ID,
                            buildActionRequiredNotification(
                                getString(R.string.password_notification_text, pwdPrompt.archiveName)
                            )
                        )
                        return@collect
                    }
                    if (conflict != null) {
                        notificationManager.notify(
                            NOTIFICATION_ID,
                            buildActionRequiredNotification(
                                getString(R.string.conflict_notification_text, conflict.source.name)
                            )
                        )
                        return@collect
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastNotifyTime < 250L) return@collect
                    lastNotifyTime = now
                    val detailed = !foreground || state.isHidden
                    notificationManager.notify(
                        NOTIFICATION_ID,
                        buildNotification(state, showProgressBar = detailed)
                    )
                }
            }
        }

        return START_NOT_STICKY
    }

    private fun buildActionRequiredNotification(fileName: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(getString(R.string.conflict_notification_title))
            .setContentText(getString(R.string.conflict_notification_text, fileName))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun promoteToForeground(state: ActiveTaskState, showProgressBar: Boolean) {
        val notification = buildNotification(state, showProgressBar)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopServiceSafely() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(latestStartId)
    }

    private fun buildNotification(state: ActiveTaskState, showProgressBar: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FileOperationService::class.java).apply { action = ACTION_CANCEL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = buildString {
            if (state.currentItem.isNotEmpty()) append(state.currentItem)
            if (!state.isIndeterminate) {
                if (isNotEmpty()) append(" · ")
                append("${state.progressPercent}%")
            }
        }.ifEmpty { getString(R.string.task_running_in_bg) }

        val behavior = if (showProgressBar) {
            NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE
        } else {
            NotificationCompat.FOREGROUND_SERVICE_DEFERRED
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(state.title)
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(behavior)
            .addAction(0, getString(R.string.action_cancel), cancelIntent)

        if (showProgressBar) {
            builder.setProgress(100, state.progressPercent, state.isIndeterminate)
        }
        return builder.build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.task_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "file_operations_channel"
        private const val NOTIFICATION_ID = 2001
        private const val ACTION_CANCEL = "dev.cubewhy.freefilemanager.ACTION_CANCEL_TASK"
    }
}