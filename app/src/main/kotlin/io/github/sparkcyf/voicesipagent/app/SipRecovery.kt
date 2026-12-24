package io.github.sparkcyf.voicesipagent.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.PowerManager
import android.os.SystemClock
import io.github.sparkcyf.voicesipagent.pjsua2.PjsipEndpoint
import io.github.sparkcyf.voicesipagent.pjsua2.SipTransport
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal object RetryPolicy {
    fun transient(code: Int) = code == 408 || code == 0 || code in 500..504
    fun delayMs(round: Int) = when (round) {
        0 -> 120_000L
        1 -> 300_000L
        2 -> 600_000L
        else -> 900_000L
    }
    fun resetTls(round: Int, elapsed: Long, failures: Int) =
        round > 0 || elapsed >= 35_000 || (failures >= 2 && elapsed >= 5_000)
}

/** The alarm only assists a running gateway. It must never start a stopped one. */
class SipRetryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val runtime = GatewayRuntime.runningInstance() ?: return
        val pending = goAsync()
        runtime.retryAlarm(intent.getLongExtra("due", -1)) { pending.finish() }
    }
}

/** All state belongs to the gateway worker. No alarm or lock during healthy standby. */
internal class SipRecovery(
    private val app: Context,
    private val worker: ScheduledThreadPoolExecutor,
    private val canRetry: (PjsipEndpoint) -> Boolean,
    private val log: (String, Long) -> Unit,
) {
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private var endpoint: PjsipEndpoint? = null
    private var alarm: PendingIntent? = null
    private var due = -1L
    private var round = 0
    private var failures = 0
    private var since = 0L
    private var lastBoost = -120_000L
    private var lock: PowerManager.WakeLock? = null
    private var heldSince = 0L
    private var release: ScheduledFuture<*>? = null
    private var escalation: ScheduledFuture<*>? = null
    private var attemptAt = 0L

    fun registration(ep: PjsipEndpoint, code: Int?) {
        val now = SystemClock.elapsedRealtime()
        if (code == null) {
            attemptAt = now
            if (endpoint === ep) log("retry_started", now - since)
            return
        }
        if (endpoint === ep || !ep.status.ready) {
            log("register_result", code.toLong())
            if (attemptAt > 0) log("register_duration_ms", now - attemptAt)
        }
        attemptAt = 0
        if (ep.status.ready || !RetryPolicy.transient(code)) {
            cancel()
            return
        }
        if (endpoint === ep) {
            failures++
            if (escalation != null && RetryPolicy.resetTls(round, now - since, failures)) escalate()
            return
        }
        endpoint = ep
        failures = 1
        since = now
        scheduleAlarm()
        // A flapping link must not keep acquiring full wake windows.
        if (now - lastBoost < 120_000 || !available(ep)) return
        lastBoost = now
        hold(48_000)
        escalation = worker.schedule({ escalate() }, 35, TimeUnit.SECONDS)
        attempt(ep, false)
    }

    private fun available(ep: PjsipEndpoint) =
        !ep.status.ready && canRetry(ep) && connectivity.activeNetwork != null

    private fun escalate() {
        escalation?.cancel(false)
        escalation = null
        val ep = endpoint ?: return
        if (available(ep)) attempt(ep, true)
    }

    private fun attempt(ep: PjsipEndpoint, reset: Boolean) {
        val tls = reset && ep.config.transport == SipTransport.TLS
        log(if (tls) "retry_tls" else "retry_now", SystemClock.elapsedRealtime() - since)
        ep.retryRegistration(tls) { outcome -> log("retry_dispatch", outcome.toLong()) }
    }

    private fun scheduleAlarm() {
        val delay = RetryPolicy.delayMs(round)
        due = SystemClock.elapsedRealtime() + delay
        val intent = Intent(app, SipRetryReceiver::class.java).putExtra("due", due)
        val pending = PendingIntent.getBroadcast(app, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        alarm = pending
        try {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, due, pending)
            log("retry_alarm_ms", delay)
        } catch (_: SecurityException) {
            log("retry_alarm_denied", delay)
        }
    }

    fun alarm(expected: Long) {
        val ep = endpoint ?: return
        if (expected != due) return
        if (ep.status.ready) return cancel()
        val now = SystemClock.elapsedRealtime()
        log("retry_alarm_late_ms", now - due)
        round++
        scheduleAlarm()
        if (available(ep)) {
            hold(15_000)
            attempt(ep, true)
        } else log("retry_deferred", round.toLong())
    }

    private fun hold(ms: Long) {
        unlock()
        val wake = app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SimRelay:SipRecovery")
        wake.setReferenceCounted(false)
        heldSince = SystemClock.elapsedRealtime()
        wake.acquire(ms)
        lock = wake
        log("retry_wake_ms", ms)
        release = worker.schedule({ unlock() }, ms, TimeUnit.MILLISECONDS)
    }

    private fun unlock() {
        release?.cancel(false)
        release = null
        val wake = lock ?: return
        lock = null
        if (wake.isHeld) wake.release()
        log("retry_release_ms", SystemClock.elapsedRealtime() - heldSince)
    }

    fun cancel() {
        endpoint = null
        escalation?.cancel(false)
        escalation = null
        unlock()
        alarm?.let { alarms.cancel(it) }
        alarm = null
        due = -1L
        round = 0
        attemptAt = 0
    }
}
