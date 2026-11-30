package com.pitakaview.app

import com.pitakaview.app.assistant.Brain
import com.pitakaview.app.assistant.BrainChat
import com.pitakaview.app.assistant.BrainMissingException
import com.pitakaview.app.assistant.DownloadState
import com.pitakaview.app.assistant.ModelDownloads
import com.pitakaview.app.assistant.ToolSpec
import com.pitakaview.app.update.LatestRelease
import com.pitakaview.app.update.ReleaseAsset
import com.pitakaview.app.update.ReleaseSource
import com.pitakaview.app.update.UpdateSchedule
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * The app as every Robolectric test runs it (robolectric.properties names it): the real app, with no internet
 * and no WorkManager for updates. A test never reaches GitHub; one that is about updates puts in its own
 * stand-ins for GitHub and the daily look.
 */
class TestFitakaApp : FitakaApp() {
    override fun onCreate() {
        super.onCreate()
        container.releaseSource = NoInternet
        container.updateSchedule = NoSchedule
        container.modelDownloads = NoModelDownloads
        container.assistantBrain = NoBrain
    }

    /** The assistant's download, as a test sees it unless it says otherwise: nothing lined up, and never started. */
    object NoModelDownloads : ModelDownloads {
        override val state: Flow<DownloadState> = flowOf(DownloadState.None)
        override fun start() = Unit
        override fun cancel() = Unit
    }

    /** The model, as a test sees it unless it puts in a scripted one: not on the phone. */
    object NoBrain : Brain {
        override suspend fun chat(system: String, tools: List<ToolSpec>): BrainChat = throw BrainMissingException()
        override suspend fun json(system: String, prompt: String, schemaJson: String): String = throw BrainMissingException()
        override suspend fun readImage(system: String, image: ByteArray, prompt: String, schemaJson: String): String = throw BrainMissingException()
    }

    /** GitHub, as a test sees it unless it says otherwise: out of reach. */
    object NoInternet : ReleaseSource {
        override suspend fun latest(): LatestRelease? = throw IOException("tests have no internet")
        override suspend fun text(asset: ReleaseAsset, maxBytes: Int): String = throw IOException("tests have no internet")
        override suspend fun download(asset: ReleaseAsset, to: File, progress: (Long) -> Unit): String = throw IOException("tests have no internet")
    }

    object NoSchedule : UpdateSchedule {
        override suspend fun ensure() = Unit
        override fun cancel() = Unit
    }
}
