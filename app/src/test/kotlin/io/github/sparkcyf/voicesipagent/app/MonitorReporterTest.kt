package io.github.sparkcyf.voicesipagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MonitorReporterTest {
    @Test fun requiresVerifiedHttpsWithoutRedirectOrCredentialInUrl() {
        val token = "a".repeat(40)
        MonitorReporter.validate("https://status.example.test/api/telemetry", token, true)
        for (url in listOf("http://status.example.test/api/telemetry",
            "https://user:secret@status.example.test/api/telemetry",
            "https://status.example.test/api/telemetry?token=secret",
            "https://status.example.test/api/telemetry#fragment",
            "https://status.example.test/another-path")) {
            assertThrows(IllegalArgumentException::class.java) { MonitorReporter.validate(url, token, true) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            MonitorReporter.validate("https://status.example.test/api/telemetry", "bad\r\ntoken", true)
        }
        MonitorReporter.validate("", "", false)
    }

    @Test fun journalCategoriesNeverIncludeRawFailureDetails() {
        assertEquals("sip_timeout", MonitorReporter.failureCategory("register failed: 408 Request Timeout"))
        assertEquals("sip_tls", MonitorReporter.failureCategory("TLS failed on private.example"))
        assertEquals("sip_other", MonitorReporter.failureCategory("sip:private@example.invalid"))
    }
}
