package io.legado.app.help

import io.legado.app.exception.NoStackTraceException
import kotlinx.coroutines.ensureActive
import java.util.LinkedHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** 按书源隔离的单飞、互斥与计数器状态。 */
object SourceLock {

    private const val MAX_WAIT_MS = 300_000L
    // 取消协程不会中断执行脚本的线程，需分段等待并主动检查取消状态。
    private val waitSliceNanos = TimeUnit.MILLISECONDS.toNanos(100)
    private const val MAX_COUNTERS = 4096

    private open class LockEntry {
        val lock = ReentrantLock()
        var users = 0
    }

    private class FlightRun {
        var running = true
        var failure: Throwable? = null
    }

    private class FlightEntry : LockEntry() {
        val completed = lock.newCondition()
        var currentRun: FlightRun? = null
        var leaderThread: Thread? = null
    }

    private val flights = HashMap<String, FlightEntry>()
    private val locks = HashMap<String, LockEntry>()

    /** 同名调用只执行首个动作。等待者通过缓存取结果，重入不等待自身。 */
    fun singleFlight(
        key: String,
        waitMs: Long,
        context: CoroutineContext = EmptyCoroutineContext,
        action: () -> Unit
    ) {
        validateWait(waitMs)
        context.ensureActive()
        withEntry(flights, key, ::FlightEntry) { flight ->
            flight.lock.lock()
            val leader: Boolean
            val run: FlightRun
            try {
                val currentRun = flight.currentRun
                if (currentRun?.running == true) {
                    if (flight.leaderThread === Thread.currentThread()) {
                        return@withEntry
                    }
                    run = currentRun
                    leader = false
                } else {
                    run = FlightRun()
                    flight.currentRun = run
                    flight.leaderThread = Thread.currentThread()
                    leader = true
                }
            } finally {
                flight.lock.unlock()
            }
            if (!leader) {
                val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs)
                flight.lock.lock()
                try {
                    while (run.running) {
                        context.ensureActive()
                        val remaining = deadline - System.nanoTime()
                        if (remaining <= 0L) {
                            throw NoStackTraceException("singleFlight 等待超时: $key (${waitMs}ms)")
                        }
                        try {
                            flight.completed.awaitNanos(minOf(remaining, waitSliceNanos))
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            throw NoStackTraceException("singleFlight 等待被中断: $key")
                        }
                    }
                    context.ensureActive()
                    run.failure?.let { cause ->
                        throw NoStackTraceException("singleFlight 首个调用失败: ${cause.localizedMessage}")
                            .apply { initCause(cause) }
                    }
                } finally {
                    flight.lock.unlock()
                }
                return@withEntry
            }
            try {
                context.ensureActive()
                action()
            } catch (error: Throwable) {
                flight.lock.lock()
                try {
                    run.failure = error
                } finally {
                    flight.lock.unlock()
                }
                throw error
            } finally {
                flight.lock.lock()
                try {
                    run.running = false
                    flight.leaderThread = null
                    flight.completed.signalAll()
                } finally {
                    flight.lock.unlock()
                }
            }
        }
    }

    /** 同名动作串行执行；[waitMs] 只限制获取锁的等待时间。 */
    fun lock(
        key: String,
        waitMs: Long,
        context: CoroutineContext = EmptyCoroutineContext,
        action: () -> Unit
    ) {
        validateWait(waitMs)
        context.ensureActive()
        withEntry(locks, key, ::LockEntry) { entry ->
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs)
            try {
                var remaining = TimeUnit.MILLISECONDS.toNanos(waitMs)
                while (!entry.lock.tryLock(minOf(remaining, waitSliceNanos), TimeUnit.NANOSECONDS)) {
                    context.ensureActive()
                    remaining = deadline - System.nanoTime()
                    if (remaining <= 0L) {
                        throw NoStackTraceException("lock 等待超时: $key (${waitMs}ms)")
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw NoStackTraceException("lock 等待被中断: $key")
            }
            try {
                context.ensureActive()
                action()
            } finally {
                entry.lock.unlock()
            }
        }
    }

    private fun <T : LockEntry> withEntry(
        entries: HashMap<String, T>,
        key: String,
        create: () -> T,
        action: (T) -> Unit
    ) {
        // 仅在取还条目时锁表，绝不在表锁内执行或等待书源脚本。
        val entry = synchronized(entries) {
            entries.getOrPut(key, create).also { it.users++ }
        }
        try {
            action(entry)
        } finally {
            synchronized(entries) {
                entry.users--
                if (entry.users == 0) entries.remove(key)
            }
        }
    }

    private val counterLock = Any()
    private val counters = object : LinkedHashMap<String, Int>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean =
            size > MAX_COUNTERS
    }

    /** 返回递增前的值；计数器按最近使用顺序淘汰，不持久化。 */
    fun tick(key: String): Int = synchronized(counterLock) {
        val value = counters[key] ?: 0
        counters[key] = if (value == Int.MAX_VALUE) 0 else value + 1
        value
    }

    private fun validateWait(waitMs: Long) {
        if (waitMs !in 0..MAX_WAIT_MS) {
            throw NoStackTraceException("timeoutMs 必须在 0..$MAX_WAIT_MS 之间")
        }
    }
}
