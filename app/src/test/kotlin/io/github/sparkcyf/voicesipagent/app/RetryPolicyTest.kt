package io.github.sparkcyf.voicesipagent.app

import org.junit.Assert.*
import org.junit.Test

class RetryPolicyTest {
    @Test fun onlyTransientErrorsWakeTheGateway() {
        for (code in listOf(0, 408, 502, 503)) assertTrue(RetryPolicy.transient(code))
        for (code in listOf(200, 401, 403, 404, 423)) assertFalse(RetryPolicy.transient(code))
    }
    @Test fun repeatedFailuresAreRateLimited() {
        assertFalse(RetryPolicy.resetTls(0, 4999, 2))
        assertFalse(RetryPolicy.resetTls(0, 5000, 1))
        assertTrue(RetryPolicy.resetTls(0, 5000, 2))
        assertTrue(RetryPolicy.resetTls(0, 35000, 1))
        assertEquals(listOf(120L, 300L, 600L, 900L, 900L), (0..4).map { RetryPolicy.delayMs(it) / 1000 })
    }
}
