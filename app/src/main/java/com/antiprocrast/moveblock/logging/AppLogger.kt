package com.antiprocrast.moveblock.logging

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object AppLogger {

    private const val LOG_FILE_NAME = "moveblock_logs.txt"
    private const val MAX_FILE_BYTES = 200 * 1024L // 200 KB
    private const val MAX_MEMORY_LINES = 500

    private val formatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    private val lock = Any()

    @Volatile
    private var logFile: File? = null

    private val _logsFlow = MutableStateFlow<List<String>>(emptyList())
    val logsFlow: StateFlow<List<String>> = _logsFlow.asStateFlow()

    fun init(context: Context) {
        synchronized(lock) {
            if (logFile != null) return
            val file = File(context.applicationContext.filesDir, LOG_FILE_NAME)
            if (!file.exists()) {
                runCatching { file.createNewFile() }
            }
            logFile = file
            reloadFromDiskLocked()
        }
    }

    fun d(tag: String, message: String) {
        Log.d(tag, message)
        append("D", tag, message, syncFlush = false)
    }

    fun i(tag: String, message: String) {
        Log.i(tag, message)
        append("I", tag, message, syncFlush = false)
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        Log.w(tag, message, throwable)
        val fullMessage = buildMessage(message, throwable)
        append("W", tag, fullMessage, syncFlush = false)
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        Log.e(tag, message, throwable)
        val fullMessage = buildMessage(message, throwable)
        append("E", tag, fullMessage, syncFlush = true)
    }

    fun eSync(tag: String, message: String, throwable: Throwable? = null) {
        Log.e(tag, message, throwable)
        val fullMessage = buildMessage(message, throwable)
        append("FATAL", tag, fullMessage, syncFlush = true)
    }

    fun getAllLogsText(): String {
        synchronized(lock) {
            val file = logFile
            if (file != null && file.exists()) {
                return runCatching { file.readText(Charsets.UTF_8) }
                    .getOrElse { _logsFlow.value.joinToString("\n") }
            }
            return _logsFlow.value.joinToString("\n")
        }
    }

    fun clear() {
        synchronized(lock) {
            runCatching {
                logFile?.writeText("", Charsets.UTF_8)
            }
            _logsFlow.value = emptyList()
        }
        i("AppLogger", "Логи очищены пользователем")
    }

    private fun buildMessage(message: String, throwable: Throwable?): String {
        if (throwable == null) return message
        return "$message\n${Log.getStackTraceString(throwable).trimEnd()}"
    }

    private fun append(level: String, tag: String, message: String, syncFlush: Boolean) {
        val timestamp = LocalDateTime.now().format(formatter)
        val entry = "[$timestamp] [$level/$tag] $message"

        synchronized(lock) {
            val current = _logsFlow.value.toMutableList()
            current.add(entry)
            if (current.size > MAX_MEMORY_LINES) {
                val trimCount = current.size - MAX_MEMORY_LINES
                repeat(trimCount) { current.removeAt(0) }
            }
            _logsFlow.value = current

            val file = logFile ?: return
            runCatching {
                if (file.length() > MAX_FILE_BYTES) {
                    trimFileLocked(file)
                }
                file.outputStream().let { fos ->
                    // Открываем в режиме append вручную для гарантированного fd.sync() при краше
                    fos.close()
                }
                java.io.FileOutputStream(file, true).use { stream ->
                    stream.write((entry + "\n").toByteArray(Charsets.UTF_8))
                    stream.flush()
                    if (syncFlush) {
                        runCatching { stream.fd.sync() }
                    }
                }
            }.onFailure { err ->
                Log.e("AppLogger", "Ошибка записи в файл логов", err)
            }
        }
    }

    private fun trimFileLocked(file: File) {
        runCatching {
            val text = file.readText(Charsets.UTF_8)
            val lines = text.lines()
            val keep = lines.takeLast(lines.size / 2)
            file.writeText(keep.joinToString("\n") + "\n", Charsets.UTF_8)
        }
    }

    private fun reloadFromDiskLocked() {
        val file = logFile ?: return
        runCatching {
            if (file.exists()) {
                val text = file.readText(Charsets.UTF_8)
                if (text.isNotBlank()) {
                    val lines = text.lines().filter { it.isNotBlank() }.takeLast(MAX_MEMORY_LINES)
                    _logsFlow.value = lines
                }
            }
        }
    }
}
