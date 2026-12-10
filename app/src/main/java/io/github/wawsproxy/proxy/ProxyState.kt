package io.github.wawsproxy.proxy

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class ProxyStatus { STOPPED, STARTING, RUNNING, ERROR }

/** Global, observable state of the proxy, shared by the service and the UI. */
object ProxyRuntime {
    val status = MutableStateFlow(ProxyStatus.STOPPED)
    val message = MutableStateFlow("")

    fun set(status: ProxyStatus, message: String = "") {
        this.message.value = message
        this.status.value = status
    }
}

object ProxyLog {
    private const val TAG = "WaWsProxy"
    private const val MAX_LINES = 300
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines

    fun i(msg: String) = add('I', msg)
    fun w(msg: String) = add('W', msg)
    fun e(msg: String) = add('E', msg)

    @Synchronized
    private fun add(level: Char, msg: String) {
        when (level) {
            'E' -> Log.e(TAG, msg)
            'W' -> Log.w(TAG, msg)
            else -> Log.i(TAG, msg)
        }
        val line = "${timeFormat.format(Date())} $level  $msg"
        _lines.value = (_lines.value + line).takeLast(MAX_LINES)
    }

    @Synchronized
    fun clear() {
        _lines.value = emptyList()
    }
}

object ProxyStats {
    val active = AtomicInteger()
    val total = AtomicLong()
    val failed = AtomicLong()
    val bytesUp = AtomicLong()
    val bytesDown = AtomicLong()

    data class Snapshot(
        val active: Int,
        val total: Long,
        val failed: Long,
        val bytesUp: Long,
        val bytesDown: Long,
    )

    fun snapshot() = Snapshot(active.get(), total.get(), failed.get(), bytesUp.get(), bytesDown.get())

    fun reset() {
        active.set(0); total.set(0); failed.set(0); bytesUp.set(0); bytesDown.set(0)
    }
}

fun formatBytes(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024L * 1024 -> String.format(Locale.US, "%.1f KB", b / 1024.0)
    b < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", b / 1024.0 / 1024.0)
    else -> String.format(Locale.US, "%.2f GB", b / 1024.0 / 1024.0 / 1024.0)
}
