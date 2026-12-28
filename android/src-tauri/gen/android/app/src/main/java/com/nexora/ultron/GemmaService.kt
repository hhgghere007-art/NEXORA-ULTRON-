package com.nexora.ultron

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Downloads Gemma while you do other things: a foreground service, so Android lets it finish. */
class GemmaService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try { show() } catch (_: Exception) { stopSelf(); return START_NOT_STICKY }
        if (work?.isAlive == true && !stop.get()) return START_NOT_STICKY // already on its way
        val before = work
        val mine = AtomicBoolean(false)
        stop = mine
        phase = "loading"
        work = Thread {
            before?.join() // never two writers on one file
            fetch(mine)
            if (stop === mine) {
                phase = "idle"
                stopSelf()
            }
        }.also { it.start() }
        return START_NOT_STICKY
    }

    private fun fetch(mine: AtomicBoolean) {
        val part = part(this) ?: return
        val prefs = prefs(this)
        val wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ultron:gemma")
        @Suppress("DEPRECATION")
        val wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ultron:gemma")
        val network = getSystemService(ConnectivityManager::class.java)
        try {
            wake.acquire(6 * 3600_000L)
            wifi.acquire()
            @Suppress("DEPRECATION")
            val done = GemmaFetch(
                MODEL_URL, part, SIZE, { mine.get() },
                mayUse = { network.activeNetworkInfo?.isRoaming != true }, // never 2.5 GB at roaming prices
                waiting = { if (!mine.get()) phase = if (it) "waiting" else "loading" },
            ).run()
            if (done) check(part, mine)
        } catch (_: Exception) {
            // what arrived stays: Resume carries on
        } finally {
            if (wifi.isHeld) wifi.release()
            if (wake.isHeld) wake.release()
            if (!mine.get()) prefs.edit().putBoolean(WANTED, false).apply() // over, one way or the other
        }
    }

    /** Only the exact file Google published is ever loaded. */
    private fun check(part: File, mine: AtomicBoolean) {
        if (mine.get()) return
        phase = "checking"
        val sha = MessageDigest.getInstance("SHA-256")
        part.inputStream().use { f ->
            val buf = ByteArray(1 shl 20)
            while (!mine.get()) { val n = f.read(buf); if (n < 0) break; sha.update(buf, 0, n) }
        }
        if (mine.get()) return
        val ok = sha.digest().joinToString("") { "%02x".format(it) } == SHA256 && model(this)?.let { part.renameTo(it) } == true
        if (!ok) {
            part.delete()
            prefs(this).edit().putBoolean(FAILED, true).apply()
        }
    }

    private fun show() {
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel("gemma", "Gemma download", NotificationManager.IMPORTANCE_LOW))
            Notification.Builder(this, "gemma")
        } else @Suppress("DEPRECATION") Notification.Builder(this)
        val note = builder.setContentTitle("Downloading Gemma for Ultron").setSmallIcon(android.R.drawable.stat_sys_download).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(1, note)
    }

    /** Android 15 ends a long download service after some hours: stop cleanly, Resume carries on. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        halt()
        stopSelf()
    }

    private fun halt() {
        stop.set(true)
        phase = "idle"
    }

    override fun onDestroy() {
        halt()
        super.onDestroy()
    }

    companion object {
        // Gemma 4 E2B (Apache 2.0), text and pictures, pinned to one published version.
        const val MODEL_URL = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/c6a1202a829ddd234650c1adaebfa7215c935c8b/gemma-4-E2B-it.litertlm"
        const val SIZE = 2_481_831_936L
        const val SHA256 = "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415"
        const val FAILED = "failed"
        const val WANTED = "wanted" // you asked for it and have not paused it

        // Shared by every instance: a new service may start while the last one's thread is still ending.
        private var stop = AtomicBoolean(true)
        private var work: Thread? = null

        /** idle, loading, waiting or checking. */
        @Volatile var phase = "idle"
            private set

        fun prefs(c: Context) = c.getSharedPreferences("gemma", Context.MODE_PRIVATE)
        fun model(c: Context) = c.getExternalFilesDir(null)?.let { File(it, "gemma.litertlm") }
        fun part(c: Context) = c.getExternalFilesDir(null)?.let { File(it, "gemma.download") }

        fun start(c: Context) {
            prefs(c).edit().putBoolean(WANTED, true).remove(FAILED).commit()
            val intent = Intent(c, GemmaService::class.java)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(intent) else c.startService(intent)
        }

        fun stop(c: Context) {
            prefs(c).edit().putBoolean(WANTED, false).commit()
            c.stopService(Intent(c, GemmaService::class.java))
        }
    }
}
