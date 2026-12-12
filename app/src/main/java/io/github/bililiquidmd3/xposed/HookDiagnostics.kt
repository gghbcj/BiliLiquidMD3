package io.github.bililiquidmd3.xposed

import de.robv.android.xposed.XposedBridge
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lightweight, zero-overhead diagnostics recorder for long-term maintenance:
 * tracks resolved obfuscated classes, hook installation counts, and the latest caught hook exceptions
 * without ever crashing the host process.
 */
object HookDiagnostics {

    private const val TAG = "[BiliLiquidMD3:Diag]"
    private const val MAX_ERRORS = 15

    @Volatile
    var resolvedSummary: String = "pending"
        private set

    private val errorCount = AtomicInteger(0)
    private val recentErrors = ConcurrentLinkedDeque<String>()

    fun recordResolution(summary: String) {
        resolvedSummary = summary
    }

    fun recordError(scope: String, throwable: Throwable) {
        val count = errorCount.incrementAndGet()
        val msg = "$scope: ${throwable.javaClass.simpleName}: ${throwable.message.orEmpty().take(120)}"
        recentErrors.addFirst(msg)
        while (recentErrors.size > MAX_ERRORS) {
            recentErrors.pollLast()
        }
        if (count <= 20) {
            XposedBridge.log("$TAG #$count $msg")
        }
    }

    inline fun <T> guarded(scope: String, block: () -> T): T? {
        return try {
            block()
        } catch (t: Throwable) {
            recordError(scope, t)
            null
        }
    }
}
