package org.oncraft.net.mode

import org.oncraft.core.errors.Result
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetProtocolException
import java.util.concurrent.TimeUnit
import kotlin.test.fail

internal fun failureCode(result: Result<*>): NetErrorCode {
    val failure = result as? Result.Failure ?: fail("Expected a failure, got $result")
    val error = failure.error as? NetProtocolException
        ?: fail("Expected NetProtocolException, got ${failure.error}")
    return error.code
}

internal fun awaitCondition(
    timeoutMillis: Long = 5_000L,
    message: String = "condition was not met before timeout",
    condition: () -> Boolean,
): Boolean {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
    while (System.nanoTime() < deadline) {
        if (condition()) return true
        Thread.sleep(1)
    }
    if (condition()) return true
    fail(message)
}
