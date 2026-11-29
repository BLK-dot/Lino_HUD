package com.blkdot.linohud

import android.content.Context
import org.vosk.Model
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Downloads and installs the official small Spanish Vosk model once, in app-private storage.
 * Audio and recognition stay on-device; the model download is the only network operation.
 */
object VoskModelManager {
    private const val MODEL_NAME = "vosk-model-small-es-0.42"
    private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-es-0.42.zip"
    private const val MIN_ARCHIVE_BYTES = 20L * 1024L * 1024L
    private val mutex = Mutex()

    @Volatile
    private var cachedModel: Model? = null

    suspend fun load(
        context: Context,
        onProgress: (Int) -> Unit = {}
    ): Model {
        cachedModel?.let { return it }
        mutex.lock()
        try {
            cachedModel?.let { return it }
            return withContext(Dispatchers.IO) {
                cachedModel?.let { return@withContext it }
                val root = File(context.filesDir, "voice-models")
                val target = File(root, MODEL_NAME)
                if (!isValidModel(target)) {
                    root.mkdirs()
                    val archive = File(root, "$MODEL_NAME.zip")
                    val staging = File(root, "$MODEL_NAME.installing")
                    staging.deleteRecursively()
                    try {
                        if (!archive.isFile || archive.length() < MIN_ARCHIVE_BYTES) {
                            downloadModel(archive, onProgress)
                        }
                        extractSafely(archive, staging)
                        val extracted = staging.walkTopDown().firstOrNull {
                            it.isDirectory && File(it, "am/final.mdl").isFile
                        } ?: throw IllegalStateException("El archivo descargado no contiene un modelo Vosk válido.")
                        target.deleteRecursively()
                        if (extracted.absolutePath == staging.absolutePath) {
                            check(staging.renameTo(target)) { "No se pudo instalar el modelo de voz." }
                        } else {
                            check(extracted.renameTo(target)) { "No se pudo mover el modelo de voz a su ubicación final." }
                            staging.deleteRecursively()
                        }
                        archive.delete()
                    } catch (error: Exception) {
                        staging.deleteRecursively()
                        throw error
                    }
                }
                if (!isValidModel(target)) {
                    throw IllegalStateException("El modelo español de Vosk está incompleto.")
                }
                Model(target.absolutePath).also { cachedModel = it }
            }
        } finally {
            mutex.unlock()
        }
    }

    private fun isValidModel(directory: File): Boolean =
        File(directory, "am/final.mdl").isFile &&
            File(directory, "conf/model.conf").isFile &&
            File(directory, "graph/Gr.fst").isFile

    private fun downloadModel(destination: File, onProgress: (Int) -> Unit) {
        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "Lino-HUD/0.1 (Android)")
        }
        try {
            connection.connect()
            check(connection.responseCode in 200..299) {
                "No se pudo descargar el modelo español (HTTP ${connection.responseCode})."
            }
            val total = connection.contentLengthLong
            val temporary = File(destination.parentFile, destination.name + ".part")
            temporary.delete()
            BufferedInputStream(connection.inputStream).use { input ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        copied += count
                        if (total > 0L) onProgress(((copied * 100L) / total).toInt().coerceIn(0, 100))
                    }
                    output.fd.sync()
                }
            }
            check(temporary.length() >= MIN_ARCHIVE_BYTES) {
                "La descarga del modelo está incompleta. Compruebe la conexión e inténtelo de nuevo."
            }
            destination.delete()
            check(temporary.renameTo(destination)) { "No se pudo guardar el modelo descargado." }
        } finally {
            connection.disconnect()
        }
    }

    private fun extractSafely(archive: File, destination: File) {
        destination.mkdirs()
        val canonicalRoot = destination.canonicalPath + File.separator
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val output = File(destination, entry.name)
                val canonicalOutput = output.canonicalPath
                check(canonicalOutput.startsWith(canonicalRoot) || canonicalOutput == destination.canonicalPath) {
                    "El archivo del modelo contiene una ruta no válida."
                }
                if (entry.isDirectory) {
                    output.mkdirs()
                } else {
                    output.parentFile?.mkdirs()
                    FileOutputStream(output).use { stream ->
                        zip.copyTo(stream)
                    }
                }
                zip.closeEntry()
            }
        }
    }
}
