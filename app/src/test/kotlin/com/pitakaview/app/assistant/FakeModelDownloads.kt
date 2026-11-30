package com.pitakaview.app.assistant

import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.flow.MutableStateFlow

/** The model download, as a test drives it: it counts starts and stops, and shows whatever state the test sets. */
class FakeModelDownloads : ModelDownloads {
    override val state = MutableStateFlow<DownloadState>(DownloadState.None)
    var starts = 0
        private set
    var cancels = 0
        private set

    override fun start() {
        starts++
        state.value = DownloadState.Waiting
    }

    override fun cancel() {
        cancels++
        state.value = DownloadState.None
    }
}

/**
 * Puts a model file of the real size where the app looks for it, without writing 3.66 GB: a sparse file
 * takes no room on the disk. Only its size is ever looked at outside the phone.
 */
fun modelOnPhone(files: ModelFiles): File {
    val file = files.file
    file.parentFile?.mkdirs()
    RandomAccessFile(file, "rw").use { it.setLength(AssistantModel.SIZE_BYTES) }
    return file
}
