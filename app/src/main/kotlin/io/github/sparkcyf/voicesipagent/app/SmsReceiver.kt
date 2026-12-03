package io.github.sparkcyf.voicesipagent.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

/** Receives only new carrier SMS; never requests SEND_SMS or the default SMS role. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (parts.isNullOrEmpty()) return
        val sub = intent.getIntExtra("subscription", -1)
        val id = SmsPolicy.identity(sub, parts.map { it.pdu })
        val pending = goAsync()
        GatewayRuntime.get(context).receiveSms(id, parts.first().originatingAddress.orEmpty(),
            parts.joinToString("") { it.messageBody.orEmpty() }, parts.first().timestampMillis, sub) { pending.finish() }
    }
}
