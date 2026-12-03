package io.github.sparkcyf.voicesipagent.app

import java.security.MessageDigest

internal object SmsPolicy {
    fun identity(subscription: Int, pdus: List<ByteArray>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(subscription).array())
        pdus.forEach { pdu ->
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(pdu.size).array())
            digest.update(pdu)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    fun retryDelay(previousAttempts: Int) = minOf(900000L, 30000L * (1L shl previousAttempts.coerceIn(0,5)))
}
