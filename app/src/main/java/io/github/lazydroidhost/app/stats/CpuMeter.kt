package io.github.lazydroidhost.app.stats

import android.os.Debug
import kotlinx.coroutines.ThreadContextElement
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext

/**
 * Adds up the processor time of all coroutines that have it in their context. Android only knows the time of the whole app,
 * and all websites are in the same one. What Kotlin and Java do in between, such as cleaning up memory, is in nobody's.
 */
class CpuMeter(private val clock: () -> Long = Debug::threadCpuTimeNanos) : ThreadContextElement<Long> {
    private val nanos = AtomicLong()
    val millis: Long get() = nanos.get() / 1_000_000

    override val key: CoroutineContext.Key<*> get() = Key

    override fun updateThreadContext(context: CoroutineContext): Long {
        // One coroutine can start another in the middle of itself. That time is already being counted.
        if (counting.get() == true) return NESTED
        counting.set(true)
        return clock()
    }

    override fun restoreThreadContext(context: CoroutineContext, oldState: Long) {
        if (oldState == NESTED) return
        nanos.addAndGet((clock() - oldState).coerceAtLeast(0))
        counting.set(false)
    }

    companion object Key : CoroutineContext.Key<CpuMeter> {
        private const val NESTED = Long.MIN_VALUE
        private val counting = ThreadLocal<Boolean>()
    }
}
