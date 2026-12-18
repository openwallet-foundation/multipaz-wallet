package org.multipaz.wallet.android

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Shares one successfully initialized value across callers. Failed or cancelled attempts can be retried. */
internal class SuspendInitializer<T : Any>(private val initialize: suspend () -> T) {
    private val mutex = Mutex()
    private var value: T? = null

    suspend fun get(): T = mutex.withLock {
        value ?: initialize().also { value = it }
    }
}