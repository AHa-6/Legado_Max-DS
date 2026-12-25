package io.legado.app.help

import io.legado.app.exception.NoStackTraceException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceLockTest {

    @Test
    fun `single flight skips reentry and a busy caller cannot start a second action`() {
        val key = "source-a:refresh"
        val actionCount = AtomicInteger()
        val pool = Executors.newFixedThreadPool(7)
        try {
            SourceLock.singleFlight(key, 5_000) {
                actionCount.incrementAndGet()
                SourceLock.singleFlight(key, 0) { actionCount.incrementAndGet() }
                val callers = List(7) {
                    pool.submit {
                        assertThrows(NoStackTraceException::class.java) {
                            SourceLock.singleFlight(key, 0) { actionCount.incrementAndGet() }
                        }
                    }
                }
                callers.forEach { it.get(5, TimeUnit.SECONDS) }
            }
            assertEquals(1, actionCount.get())
            SourceLock.singleFlight(key, 0) { actionCount.incrementAndGet() }
            assertEquals(2, actionCount.get())
        } finally {
            pool.shutdownNow()
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `a cancelled waiter leaves both queues without executing the callback`() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            for (flight in listOf(true, false)) {
                val job = kotlinx.coroutines.Job()
                val starting = CountDownLatch(1)
                val leader = {
                    val waiter = executor.submit {
                        starting.countDown()
                        assertThrows(kotlinx.coroutines.CancellationException::class.java) {
                            if (flight) SourceLock.singleFlight("cancel", 10_000, job) { error("unexpected action") }
                            else SourceLock.lock("cancel", 10_000, job) { error("unexpected action") }
                        }
                    }
                    assertTrue(starting.await(5, TimeUnit.SECONDS))
                    job.cancel()
                    waiter.get(3, TimeUnit.SECONDS)
                    Unit
                }
                if (flight) SourceLock.singleFlight("cancel", 0, action = leader)
                else SourceLock.lock("cancel", 0, action = leader)
            }
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `lock serializes actions and tick counters are isolated by key`() {
        val callers = 8
        val ready = CountDownLatch(callers)
        val start = CountDownLatch(1)
        val active = AtomicInteger()
        val executor = Executors.newFixedThreadPool(callers)
        try {
            val futures = List(callers) {
                executor.submit {
                    ready.countDown()
                    assertTrue(start.await(5, TimeUnit.SECONDS))
                    SourceLock.lock("source-a:write", 5_000) {
                        assertEquals(1, active.incrementAndGet())
                        active.decrementAndGet()
                    }
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            futures.forEach { it.get(5, TimeUnit.SECONDS) }
            assertEquals(0, SourceLock.tick("source-a:counter"))
            assertEquals(1, SourceLock.tick("source-a:counter"))
            assertEquals(0, SourceLock.tick("source-b:counter"))
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }
}
