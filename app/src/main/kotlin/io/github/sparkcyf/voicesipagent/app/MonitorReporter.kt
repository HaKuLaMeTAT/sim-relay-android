package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import org.json.JSONObject
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Independent of SIP and Shizuku; never sends numbers, SMS bodies or credentials in reports. */
class MonitorReporter(private val app: Context, private val runtime: GatewayRuntime) {
    private val prefs = app.getSharedPreferences("status-monitor", Context.MODE_PRIVATE)
    private val executor = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "gateway-monitor").apply { isDaemon = true }
    }.apply { setKeepAliveTime(1, TimeUnit.SECONDS); allowCoreThreadTimeOut(true) }
    private var started = false
    private var lastSent = 0L
    private var lastState = ""

    @Synchronized fun start() {
        if (started || !prefs.getBoolean("enabled", false)) return
        started = true
        // No wake lock, alarm or forced wake-up. Stale reports are visible on the server.
        executor.scheduleWithFixedDelay({ tick() }, 5, 30, TimeUnit.SECONDS)
    }

    fun configure(url: String, token: String, enabled: Boolean) {
        validate(url, token, enabled)
        prefs.edit().putBoolean("enabled", enabled).putString("url", url).putString("token", token).apply()
        start()
        executor.execute { lastSent = 0; tick() }
    }

    fun status() = "monitor_enabled=${prefs.getBoolean("enabled", false)}"

    private fun tick() {
        if (!prefs.getBoolean("enabled", false)) return
        try {
            val health = runtime.health.value
            val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
            val scale = (battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
            val state = JSONObject().apply {
                put("version", 1)
                put("takeover", health.takeover)
                put("sip_ready", health.sip.ready)
                put("cellular_ready", health.cellularReady)
                put("audio_ready", health.audioReady)
                put("shizuku", when (health.shizuku.name) {
                    "CONNECTED", "SHIZUKU_NOT_RUNNING" -> health.shizuku.name
                    else -> "UNKNOWN"
                })
                put("sim_count", health.sims.size)
                put("sms_enabled", runtime.smsEnabled.value)
                put("pending_sms", runtime.smsPending.value)
                put("charging", (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0)
            }
            val signature = state.toString()
            val now = SystemClock.elapsedRealtime()
            if (signature == lastState && now - lastSent < TimeUnit.MINUTES.toMillis(30)) return
            state.put("battery", (level * 100 / scale).coerceIn(0, 100))
            state.put("uptime_seconds", now / 1000)
            val url = prefs.getString("url", "") ?: ""
            val token = prefs.getString("token", "") ?: ""
            validate(url, token, true)
            val connection = URI(url).toURL().openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Authorization", "Bearer $token")
                connection.setRequestProperty("Content-Type", "application/json")
                val bytes = state.toString().toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
                if (connection.responseCode in 200..299) {
                    connection.inputStream.close()
                    lastSent = now
                    lastState = signature
                }
            } finally { connection.disconnect() }
        } catch (_: Exception) {
            // Retry on the next scheduled tick; never log token-bearing connection exceptions.
        }
    }

    companion object {
        fun validate(url: String, token: String, enabled: Boolean) {
            if (!enabled && url.isEmpty() && token.isEmpty()) return
            val uri = runCatching { URI(url) }.getOrNull()
            require(url.length <= 512 && uri != null && uri.scheme == "https" &&
                !uri.host.isNullOrEmpty() && uri.userInfo == null && uri.fragment == null &&
                uri.query == null && uri.path == "/api/telemetry") { "invalid monitor URL" }
            require(Regex("[A-Za-z0-9_-]{32,256}").matches(token)) { "invalid monitor token" }
        }
    }
}
