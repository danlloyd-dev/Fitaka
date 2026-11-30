package com.pitakaview.app.assistant

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * The model the assistant runs: Gemma 4 E4B, instruction-tuned, in LiteRT-LM's file format, from Google's
 * LiteRT community on Hugging Face (Apache 2.0, not gated). Pinned to one commit, with its size and SHA-256
 * read from Hugging Face's API on 2026-11-30, so the file can never change under the app unnoticed.
 */
object AssistantModel {
    const val NAME = "Gemma 4 E4B"
    const val FILE_NAME = "gemma-4-E4B-it.litertlm"
    const val COMMIT = "f254b5ba6e36f7d89cc7892e268e9877bc20f0a0"
    const val URL = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/$COMMIT/$FILE_NAME"
    const val SIZE_BYTES = 3_659_530_240L
    const val SHA256 = "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0"

    /** Room the phone keeps free beyond the file itself, so the download never fills the phone. */
    const val SPARE_BYTES = 500_000_000L

    /** "3.66 GB", the way the download is described to the owner. */
    fun gigabytes(bytes: Long): String = String.format(java.util.Locale.ENGLISH, "%.2f GB", bytes / 1_000_000_000.0)
}

/** Where the model file lives: the app's own storage, which no other app can read and no backup copies. */
class ModelFiles(private val dir: File) {
    val file: File get() = File(dir, AssistantModel.FILE_NAME)

    /** The part downloaded so far. Kept between tries so a download picks up where it stopped. */
    val part: File get() = File(dir, AssistantModel.FILE_NAME + ".part")

    /** Only a finished, checked file is ever renamed to [file], so its full size means it is ready. */
    val ready: Boolean get() = file.length() == AssistantModel.SIZE_BYTES

    /** Bytes still to fetch, and whether the phone has room for them (plus [AssistantModel.SPARE_BYTES]). */
    fun roomFor(size: Long = AssistantModel.SIZE_BYTES): Boolean {
        if (file.length() == size) return true
        dir.mkdirs()
        val left = size - part.length().coerceAtMost(size)
        return dir.usableSpace >= left + AssistantModel.SPARE_BYTES
    }

    fun delete() {
        file.delete()
        part.delete()
    }
}

/** Something that serves the model file from a given byte on. An interface so the downloader is tested without the internet. */
interface ModelSource {
    /**
     * Opens the file from byte [from]. [Opened.from] says where the stream really starts: a server that
     * ignores the request for a later start sends the whole file, from 0.
     */
    fun open(from: Long): Opened

    class Opened(val from: Long, val total: Long, val stream: InputStream)
}

/** The model on Hugging Face. Follows the redirect to its file store by hand, so the Range header goes with it. */
class HuggingFaceModelSource(private val url: String = AssistantModel.URL) : ModelSource {
    override fun open(from: Long): ModelSource.Opened {
        var target = url
        repeat(MAX_REDIRECTS) {
            val c = (URL(target).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "Fitaka")
                if (from > 0) setRequestProperty("Range", "bytes=$from-")
            }
            when (val code = c.responseCode) {
                HttpURLConnection.HTTP_MOVED_PERM, HttpURLConnection.HTTP_MOVED_TEMP, HttpURLConnection.HTTP_SEE_OTHER, 307, 308 -> {
                    val next = c.getHeaderField("Location") ?: throw IOException("Redirect without a place to go")
                    c.disconnect()
                    target = URL(URL(target), next).toString()
                }
                HttpURLConnection.HTTP_PARTIAL -> {
                    // "bytes 100-3659530239/3659530240"
                    val range = c.getHeaderField("Content-Range").orEmpty()
                    val start = range.substringAfter("bytes ", "").substringBefore('-').toLongOrNull() ?: throw IOException("Unreadable Content-Range: $range")
                    val total = range.substringAfterLast('/').toLongOrNull() ?: AssistantModel.SIZE_BYTES
                    return ModelSource.Opened(start, total, c.inputStream)
                }
                HttpURLConnection.HTTP_OK -> return ModelSource.Opened(0, c.contentLengthLong.takeIf { it > 0 } ?: AssistantModel.SIZE_BYTES, c.inputStream)
                else -> {
                    c.disconnect()
                    throw IOException("The download server answered $code")
                }
            }
        }
        throw IOException("Too many redirects")
    }

    private companion object {
        const val MAX_REDIRECTS = 5
    }
}

/** Why a download stopped for good (a retry would not help). */
class ModelDownloadProblem(message: String) : Exception(message)

/**
 * Downloads the model into [files], picking up from what an earlier try left, and keeps it only if its size
 * and SHA-256 are the pinned ones. A broken connection throws IOException (try again later: nothing is
 * lost); a wrong file throws [ModelDownloadProblem] and is deleted. [progress] is told the bytes on the phone.
 */
class ModelDownloader(
    private val files: ModelFiles,
    private val source: ModelSource,
    private val size: Long = AssistantModel.SIZE_BYTES,
    private val sha256: String = AssistantModel.SHA256,
) {
    suspend fun run(progress: (Long) -> Unit) = withContext(Dispatchers.IO) {
        if (files.file.length() == size) return@withContext
        val part = files.part
        part.parentFile?.mkdirs()
        if (part.length() > size) part.delete()
        if (!files.roomFor(size)) throw ModelDownloadProblem("There is not enough free space on the phone.")

        val digest = MessageDigest.getInstance("SHA-256")
        // What an earlier try left is read back once, so the checksum covers the whole file.
        var have = part.length()
        if (have > 0) FileInputStream(part).use { it.feed(digest, have) }
        progress(have)

        val opened = source.open(have)
        if (opened.from != have) {
            // The server started elsewhere (it ignored the Range): begin again from what it sends.
            if (opened.from != 0L) {
                opened.stream.close()
                throw IOException("The server started at byte ${opened.from}, not $have")
            }
            part.delete()
            digest.reset()
            have = 0
        }
        if (opened.total != size) {
            opened.stream.close()
            throw ModelDownloadProblem("The file on the server is not the one Fitaka expects (${opened.total} bytes).")
        }
        opened.stream.use { input ->
            RandomAccessFile(part, "rw").use { out ->
                out.seek(have)
                val buffer = ByteArray(BUFFER)
                var lastTold = have
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    have += read
                    if (have > size) throw ModelDownloadProblem("The server sent more than the file's size.")
                    if (have - lastTold >= TELL_EVERY) {
                        progress(have)
                        lastTold = have
                    }
                }
            }
        }
        progress(have)
        if (have != size) throw IOException("The download stopped at $have of $size bytes")
        val got = digest.digest().joinToString("") { "%02x".format(it) }
        if (got != sha256) {
            part.delete()
            throw ModelDownloadProblem("The downloaded file did not pass its check and was removed. Try again.")
        }
        if (!part.renameTo(files.file)) throw IOException("The finished file could not be put in place")
    }

    private fun InputStream.feed(digest: MessageDigest, bytes: Long) {
        val buffer = ByteArray(BUFFER)
        var left = bytes
        while (left > 0) {
            val read = read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (read < 0) break
            digest.update(buffer, 0, read)
            left -= read
        }
    }

    private companion object {
        const val BUFFER = 256 * 1024
        /** Progress is told about every 8 MB: about 450 times for the whole file. */
        const val TELL_EVERY = 8L * 1024 * 1024
    }
}
