package io.github.sparkcyf.voicesipagent.app

import org.junit.Assert.*
import org.junit.Test

class SmsPolicyTest {
    @Test fun replayDeduplicatesButDistinctSimAndPduRemainDistinct() {
        val pdu = listOf(byteArrayOf(1,2), byteArrayOf(3,4))
        val id = SmsPolicy.identity(1,pdu)
        assertEquals(id,SmsPolicy.identity(1,pdu.map { it.clone() }))
        assertNotEquals(id,SmsPolicy.identity(2,pdu))
        assertNotEquals(id,SmsPolicy.identity(1,listOf(byteArrayOf(1),byteArrayOf(2,3,4))))
        assertNotEquals(id,SmsPolicy.identity(1,pdu.reversed()))
        assertTrue(id.matches(Regex("[0-9a-f]{64}")))
    }
    @Test fun retryBackoffRemainsBoundedAfterLongOutage() {
        assertEquals(30000L,SmsPolicy.retryDelay(0))
        assertEquals(60000L,SmsPolicy.retryDelay(1))
        assertEquals(900000L,SmsPolicy.retryDelay(10000))
        assertEquals(30000L,SmsPolicy.retryDelay(-1))
    }
}
