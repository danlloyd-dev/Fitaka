package com.pitakaview.app.assistant

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pitakaview.app.FitakaApp
import com.pitakaview.app.R
import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Where the model download stands, as the screens show it. */
sealed interface DownloadState {
    data object None : DownloadState

    /** Lined up, waiting for Wi-Fi (or for the phone to let it run). */
    data object Waiting : DownloadState
    data class Running(val bytes: Long, val total: Long) : DownloadState
    data class Failed(val message: String) : DownloadState
}

/** The model download, kept by the system. An interface so screens and rules are tested with a stand-in. */
interface ModelDownloads {
    val state: Flow<DownloadState>
    fun start()
    fun cancel()
}

/**
 * The download as WorkManager work: on Wi-Fi only (3.66 GB), picking up where it stopped after a broken
 * connection, a restart or the phone stopping it. While it runs it asks to be foreground work, so Android
 * lets it go on past its usual ten minutes; the phone shows that in its notification shade (or, with
 * notifications off, only in its list of running apps).
 */
class WorkManagerModelDownloads(private val context: Context) : ModelDownloads {
    private val work: WorkManager get() = WorkManager.getInstance(context)

    // Lazy: the container builds this class at every app start, and WorkManager must not start with it.
    override val state: Flow<DownloadState> by lazy { stateFlow() }

    private fun stateFlow(): Flow<DownloadState> = work.getWorkInfosForUniqueWorkFlow(NAME).map { infos ->
        val info = infos.lastOrNull() ?: return@map DownloadState.None
        when (info.state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                val bytes = info.progress.getLong(KEY_BYTES, -1)
                if (bytes > 0) DownloadState.Running(bytes, AssistantModel.SIZE_BYTES) else DownloadState.Waiting
            }
            WorkInfo.State.RUNNING -> DownloadState.Running(info.progress.getLong(KEY_BYTES, 0), AssistantModel.SIZE_BYTES)
            WorkInfo.State.FAILED -> DownloadState.Failed(info.outputData.getString(KEY_PROBLEM) ?: AssistantText.DOWNLOAD_FAILED)
            WorkInfo.State.SUCCEEDED, WorkInfo.State.CANCELLED -> DownloadState.None
        }
    }

    override fun start() {
        val request = OneTimeWorkRequest.Builder(ModelDownloadWorker::class.java)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresStorageNotLow(true).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, Duration.ofSeconds(30))
            .addTag(NAME)
            .build()
        // KEEP: a second tap while one is lined up or running leaves it alone.
        work.enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request)
    }

    override fun cancel() {
        work.cancelUniqueWork(NAME)
    }

    companion object {
        const val NAME = "assistant-model"
        const val KEY_BYTES = "bytes"
        const val KEY_PROBLEM = "problem"
    }
}

/** Fetches the model. The rules live in [ModelDownloader]; this only reports progress and asks to keep running. */
class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val container get() = (applicationContext as FitakaApp).container

    override suspend fun doWork(): Result {
        keepRunning(0)
        var lastPercent = -1
        return try {
            ModelDownloader(container.assistantFiles, container.modelSource).run { bytes ->
                val percent = (bytes * 100 / AssistantModel.SIZE_BYTES).toInt()
                if (percent != lastPercent) {
                    lastPercent = percent
                    setProgressAsync(Data.Builder().putLong(WorkManagerModelDownloads.KEY_BYTES, bytes).build())
                    keepRunningAsync(percent)
                }
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ModelDownloadProblem) {
            Result.failure(Data.Builder().putString(WorkManagerModelDownloads.KEY_PROBLEM, e.message).build())
        } catch (e: IOException) {
            // A broken connection: what arrived is kept, and the next try goes on from there.
            Log.w(TAG, "Model download interrupted", e)
            Result.retry()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(0)

    /** Asks to be foreground work. Refused when the app is in the background on newer Android: the work then runs as plain work. */
    private suspend fun keepRunning(percent: Int) {
        try {
            setForeground(foregroundInfo(percent))
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Could not run the download in the foreground", e)
        }
    }

    private fun keepRunningAsync(percent: Int) {
        try {
            setForegroundAsync(foregroundInfo(percent))
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Could not update the download notice", e)
        }
    }

    private fun foregroundInfo(percent: Int): ForegroundInfo {
        val manager = NotificationManagerCompat.from(applicationContext)
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName("Assistant download")
                .setDescription("While the assistant's model downloads")
                .build(),
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_update)
            .setContentTitle(AssistantText.DOWNLOAD_NOTICE)
            .setContentText("$percent%")
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private companion object {
        const val TAG = "FitakaAssistant"
        const val CHANNEL = "assistant-download"
        const val NOTIFICATION_ID = 7301
    }
}
