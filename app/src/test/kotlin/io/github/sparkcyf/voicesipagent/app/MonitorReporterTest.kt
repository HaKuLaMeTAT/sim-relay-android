package io.github.sparkcyf.voicesipagent.app

import org.junit.Assert.assertEquals
import org.junit.Test

class MonitorReporterTest {
    @Test fun journalCategoriesNeverIncludeRawFailureDetails() {
        assertEquals("sip_timeout", MonitorReporter.failureCategory("register failed: 408 Request Timeout"))
        assertEquals("sip_tls", MonitorReporter.failureCategory("TLS failed on private.example"))
        assertEquals("sip_other", MonitorReporter.failureCategory("sip:private@example.invalid"))
    }
}
