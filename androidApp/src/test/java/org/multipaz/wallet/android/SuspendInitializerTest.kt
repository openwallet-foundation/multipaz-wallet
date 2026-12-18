package org.multipaz.wallet.android

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class SuspendInitializerTest {
    @Test
    fun concurrentCallersShareInitializedValue() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var attempts = 0
        val initializer = SuspendInitializer {
            attempts++
            started.complete(Unit)
            finish.await()
            Any()
        }

        val first = async { initializer.get() }
        started.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { initializer.get() }
        finish.complete(Unit)

        assertSame(first.await(), second.await())
        assertSame(first.await(), initializer.get())
        assertEquals(1, attempts)
    }

    @Test
    fun failureCanBeRetried() = runBlocking {
        var attempts = 0
        val expected = Any()
        val initializer = SuspendInitializer {
            check(++attempts > 1)
            expected
        }

        assertThrows(IllegalStateException::class.java) {
            runBlocking { initializer.get() }
        }
        assertSame(expected, initializer.get())
        assertEquals(2, attempts)
    }

    @Test
    fun cancellationLetsAnotherCallerInitialize() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var attempts = 0
        val expected = Any()
        val initializer = SuspendInitializer {
            if (++attempts == 1) {
                started.complete(Unit)
                awaitCancellation()
            }
            expected
        }

        val first = launch { initializer.get() }
        started.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { initializer.get() }
        first.cancelAndJoin()

        assertSame(expected, second.await())
        assertSame(expected, initializer.get())
        assertEquals(2, attempts)
    }
}