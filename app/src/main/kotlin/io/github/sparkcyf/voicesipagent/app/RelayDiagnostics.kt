package io.github.sparkcyf.voicesipagent.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.sqlite.SQLiteDatabase
import android.os.PowerManager
import android.os.SystemClock
import java.io.File
import java.util.concurrent.Executor

// Only fixed labels and numeric metadata enter this journal. No raw SIP,
// network identifiers, exception text, message content or account details.
internal class RelayDiagnostics(private val app: Context, private val executor: Executor) {
    private val db by lazy {
        SQLiteDatabase.openOrCreateDatabase(File(app.noBackupFilesDir, "relay-events.db"), null).apply {
            execSQL("CREATE TABLE IF NOT EXISTS events(at_ms INTEGER, elapsed_ms INTEGER, event TEXT, value INTEGER, idle INTEGER, interactive INTEGER)")
            execSQL("CREATE INDEX IF NOT EXISTS event_time ON events(at_ms)")
        }
    }
    private val power = app.getSystemService(PowerManager::class.java)
    private var lastPrune = 0L
    private var failureSince: Long? = null
    private var lastSleep = SystemClock.elapsedRealtime() - SystemClock.uptimeMillis()

    fun start() {
        record("start")
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                record("power", if (power.isPowerSaveMode) 1 else 0)
            }
        }, filter)
    }

    fun record(event: String, value: Long = 0) {
        val wall = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val sleep = elapsed - SystemClock.uptimeMillis()
        executor.execute {
            runCatching {
                val idle = if (power.isDeviceIdleMode) 1 else 0
                val screen = if (power.isInteractive) 1 else 0
                fun insert(label: String, number: Long) {
                    db.execSQL("INSERT INTO events VALUES(?,?,?,?,?,?)",
                        arrayOf<Any>(wall, elapsed, label, number, idle, screen))
                }
                if (sleep - lastSleep >= 1000) insert("suspended_ms_since_event", sleep - lastSleep)
                lastSleep = sleep
                insert(event, value)
                if (event == "sip_down" && failureSince == null) failureSince = elapsed
                if (event == "sip_up") {
                    failureSince?.let { insert("reconnect_ms", elapsed - it) }
                    failureSince = null
                }
                prune(wall)
            }.onFailure { android.util.Log.w("RelayDiagnostics", "Journal write failed") }
        }
    }

    // Called on the same executor by the existing periodic check, even on quiet days.
    fun prune(now: Long = System.currentTimeMillis()) {
        if (lastPrune != 0L && now - lastPrune in 0L until 3_600_000L) return
        db.delete("events", "at_ms < ?", arrayOf((now - 7L * 86_400_000L).toString()))
        lastPrune = now
    }
}
