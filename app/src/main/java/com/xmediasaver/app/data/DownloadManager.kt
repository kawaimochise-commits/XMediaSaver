package com.xmediasaver.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlin.math.pow

class DownloadEngine(
    private val context: Context,
    private val httpClient: OkHttpClient
) {

    suspend fun downloadBatch(
        items: List<MediaItem>,
        ownerFolder: String,
        workers: Int,
        skipExisting: Boolean,
        onTaskUpdated: (index: Int, task: DownloadTaskItem) -> Unit
    ) = withContext(Dispatchers.IO) {
        val semaphore = Semaphore(workers.coerceIn(1, 12))
        val safeOwner = ownerFolder.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "x" }

        coroutineScope {
            items.forEachIndexed { index, item ->
                launch {
                    semaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        downloadSingle(
                            index = index,
                            item = item,
                            safeOwner = safeOwner,
                            skipExisting = skipExisting,
                            onTaskUpdated = onTaskUpdated
                        )
                    }
                }
            }
        }
    }

    private suspend fun downloadSingle(
        index: Int,
        item: MediaItem,
        safeOwner: String,
        skipExisting: Boolean,
        onTaskUpdated: (index: Int, task: DownloadTaskItem) -> Unit
    ) {
        val subDir = "XMedia/$safeOwner/${item.kind.folderName}"
        if (skipExisting && fileAlreadyExists(subDir, item.fileName)) {
            onTaskUpdated(
                index,
                DownloadTaskItem(media = item, status = DownloadStatus.SKIPPED, progress = 1f)
            )
            return
        }

        onTaskUpdated(
            index,
            DownloadTaskItem(media = item, status = DownloadStatus.DOWNLOADING, progress = 0f)
        )

        val mimeType = when (item.fileName.substringAfterLast('.').lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "mp4" -> "video/mp4"
            else -> "image/jpeg"
        }

        var lastError = ""
        for (attempt in 0 until MAX_RETRIES) {
            currentCoroutineContext().ensureActive()
            try {
                val request = Request.Builder()
                    .url(item.url)
                    .header("User-Agent", "Mozilla/5.0")
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        val code = response.code
                        if (code in setOf(403, 404, 410)) {
                            lastError = "HTTP $code (skipped retry)"
                            onTaskUpdated(
                                index,
                                DownloadTaskItem(
                                    media = item,
                                    status = DownloadStatus.FAILED,
                                    error = lastError
                                )
                            )
                            return
                        }
                        throw IOException("HTTP $code")
                    }

                    val body = response.body ?: throw IOException("Empty response")
                    val contentLength = body.contentLength()
                    val saver = openOutput(subDir, item.fileName, mimeType)
                    var got = 0L
                    var lastReport = 0L

                    try {
                        body.byteStream().use { input ->
                            saver.stream.use { output ->
                                val buffer = ByteArray(1 shl 15) // 32 KB chunks
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    output.write(buffer, 0, read)
                                    got += read
                                    val now = System.currentTimeMillis()
                                    if (now - lastReport > 120) {
                                        lastReport = now
                                        val progress = if (contentLength > 0) {
                                            (got.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f)
                                        } else {
                                            0.5f
                                        }
                                        onTaskUpdated(
                                            index,
                                            DownloadTaskItem(
                                                media = item,
                                                status = DownloadStatus.DOWNLOADING,
                                                progress = progress,
                                                bytesRead = got,
                                                totalBytes = contentLength.coerceAtLeast(0L)
                                            )
                                        )
                                    }
                                }
                                output.flush()
                            }
                        }

                        if (contentLength > 0 && got < contentLength) {
                            throw IOException("Incomplete download ($got/$contentLength bytes)")
                        }
                        saver.commit()
                    } catch (e: Throwable) {
                        saver.abort()
                        throw e
                    }
                }

                onTaskUpdated(
                    index,
                    DownloadTaskItem(
                        media = item,
                        status = DownloadStatus.COMPLETED,
                        progress = 1f
                    )
                )
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message ?: "Download failed"
                if (attempt < MAX_RETRIES - 1) {
                    val backoffMs = (2.0.pow(attempt) * 1000L).toLong()
                    delay(backoffMs)
                }
            }
        }

        onTaskUpdated(
            index,
            DownloadTaskItem(
                media = item,
                status = DownloadStatus.FAILED,
                error = lastError
            )
        )
    }

    private fun fileAlreadyExists(subDir: String, fileName: String): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$subDir/"
            val projection = arrayOf(MediaStore.Downloads._ID)
            val selection =
                "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} = ?"
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                arrayOf(fileName, relativePath),
                null
            )?.use { cursor -> cursor.moveToFirst() } ?: false
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                subDir
            )
            File(dir, fileName).exists()
        }
    }

    private fun openOutput(subDir: String, fileName: String, mimeType: String): OutputHandle {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/$subDir/"
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri: Uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Could not create MediaStore entry for $fileName")
            val stream = resolver.openOutputStream(uri)
                ?: run {
                    resolver.delete(uri, null, null)
                    throw IOException("Could not open output stream for $fileName")
                }
            object : OutputHandle {
                override val stream: OutputStream = stream
                override fun commit() {
                    val doneValues = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    resolver.update(uri, doneValues, null, null)
                }

                override fun abort() {
                    resolver.delete(uri, null, null)
                }
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                subDir
            )
            if (!dir.exists() && !dir.mkdirs()) {
                throw IOException("Could not create folder ${dir.absolutePath}")
            }
            val partFile = File(dir, "$fileName.part")
            val finalFile = File(dir, fileName)
            val stream = FileOutputStream(partFile)
            object : OutputHandle {
                override val stream: OutputStream = stream
                override fun commit() {
                    if (finalFile.exists()) finalFile.delete()
                    if (!partFile.renameTo(finalFile)) {
                        throw IOException("Could not finalize $fileName")
                    }
                }

                override fun abort() {
                    partFile.delete()
                }
            }
        }
    }

    private interface OutputHandle {
        val stream: OutputStream
        fun commit()
        fun abort()
    }

    companion object {
        private const val MAX_RETRIES = 5
    }
}
