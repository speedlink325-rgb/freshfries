package com.freshfriesiq.orders

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

class OrderAlertService : Service() {

    companion object {
        const val CHANNEL_MONITOR_ID = "freshfries_order_monitor_channel"
        const val CHANNEL_ALERT_ID = "freshfries_new_order_alert_channel"
        const val MONITOR_NOTIFICATION_ID = 1001
        const val ALERT_NOTIFICATION_ID = 1002

        const val ACTION_START_MONITOR = "com.freshfriesiq.orders.action.START_MONITOR"
        const val ACTION_TRIGGER_ALERT = "com.freshfriesiq.orders.action.TRIGGER_ALERT"
        const val ACTION_STOP_ALERT = "com.freshfriesiq.orders.action.STOP_ALERT"
        const val ACTION_STOP_SERVICE = "com.freshfriesiq.orders.action.STOP_SERVICE"

        private const val BASE_URL = "https://freshfriesiq.com"
        private const val ORDERS_ENDPOINT = "/home/api_get_pending_orders.php"
        private const val API_KEY = "speedlink147147"
        private const val POLL_INTERVAL_MS = 6000L
        private const val CHIME_REPEAT_MS = 3500L
        private const val PREFS_NAME = "freshfries_alert_prefs"
        private const val ACTIVITY_PREFS_NAME = "freshfries_activity_alert_prefs"
        private const val KEY_NOTIFIED_IDS = "notified_order_ids"
        private const val KEY_ACTIVITY_NOTIFIED_IDS = "activity_notified_order_ids"
    }

    private val handler = Handler(Looper.getMainLooper())
    @Volatile
    private var isAlertRinging = false
    @Volatile
    private var isPolling = false
    @Volatile
    private var isCheckingOrders = false
    @Volatile
    private var currentAudioTrack: AudioTrack? = null

    private val chimeRunnable = object : Runnable {
        override fun run() {
            if (!isAlertRinging) return
            playModernChime()
            vibrateOnce()
            handler.postDelayed(this, CHIME_REPEAT_MS)
        }
    }

    private val backgroundPollRunnable = object : Runnable {
        override fun run() {
            if (!isPolling) return
            checkNewOrdersInBackground()
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        startForeground(MONITOR_NOTIFICATION_ID, buildMonitorNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_MONITOR -> {
                if (!isPolling) {
                    isPolling = true
                    handler.removeCallbacks(backgroundPollRunnable)
                    handler.post(backgroundPollRunnable)
                }
            }
            ACTION_TRIGGER_ALERT -> {
                val orderRef = intent.getStringExtra("order_ref").orEmpty()
                val customerName = intent.getStringExtra("customer_name").orEmpty()
                val isReservation = intent.getBooleanExtra("is_reservation", false)
                startRingingAlert(orderRef, customerName, isReservation)
            }
            ACTION_STOP_ALERT -> {
                stopRingingAlert()
            }
            ACTION_STOP_SERVICE -> {
                stopRingingAlert()
                isPolling = false
                handler.removeCallbacksAndMessages(null)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            else -> {
                if (!isPolling) {
                    isPolling = true
                    handler.removeCallbacks(backgroundPollRunnable)
                    handler.post(backgroundPollRunnable)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        stopRingingAlert()
        isPolling = false
        handler.removeCallbacksAndMessages(null)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun isAlertableJsonObject(obj: JSONObject, status: String, isReservation: Boolean): Boolean {
        val completedAt = obj.optString("completed_at", obj.optString("delivered_at", "")).trim()
        if (completedAt.isNotEmpty() && completedAt != "0000-00-00 00:00:00") return false

        val terminalStatuses = setOf(
            "completed", "done", "delivered", "finished", "fulfilled",
            "cancelled", "canceled", "rejected", "refused"
        )
        if (status in terminalStatuses) return false
        if (status in setOf("pending", "new", "waiting")) return true
        if (isReservation && status in setOf("preparing", "accepted", "confirmed", "cooking", "reserved", "booked")) {
            return true
        }
        return false
    }

    private fun detectReservationFromJson(obj: JSONObject): Boolean {
        if (obj.optBoolean("is_reservation", false)) return true
        val orderType = obj.optString(
            "order_type",
            obj.optString("delivery_type", obj.optString("service_type", obj.optString("type", "")))
        ).lowercase(Locale.ROOT).trim()
        val notes = obj.optString("notes", obj.optString("order_notes", "")).lowercase(Locale.ROOT)
        val details = obj.optString("details", obj.optString("order_details", "")).lowercase(Locale.ROOT)
        val address = obj.optString("address", "").lowercase(Locale.ROOT)
        val keywords = listOf("reservation", "booking", "book", "pickup", "pick_up", "takeaway", "take_away", "dine_in", "حجز")
        return keywords.any { kw ->
            orderType == kw ||
                orderType.contains(kw) ||
                notes.contains(kw) ||
                details.contains(kw) ||
                address.contains(kw)
        }
    }

    private fun startRingingAlert(orderRef: String, customerName: String, isReservation: Boolean) {
        updateAlertNotification(orderRef, customerName, isReservation)
        if (isAlertRinging) return
        isAlertRinging = true
        handler.removeCallbacks(chimeRunnable)
        handler.post(chimeRunnable)
    }

    private fun releaseCurrentAudioTrack() {
        try {
            currentAudioTrack?.let { track ->
                try {
                    if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        track.stop()
                    }
                } catch (_: Throwable) {
                }
                try {
                    track.release()
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        } finally {
            currentAudioTrack = null
        }
    }

    private fun stopRingingAlert() {
        isAlertRinging = false
        handler.removeCallbacks(chimeRunnable)
        releaseCurrentAudioTrack()
        try {
            @Suppress("DEPRECATION")
            val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            vibrator?.cancel()
        } catch (_: Throwable) {
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(ALERT_NOTIFICATION_ID)
    }

    private fun vibrateOnce() {
        if (!isAlertRinging) return
        try {
            @Suppress("DEPRECATION")
            val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(
                    VibrationEffect.createWaveform(
                        longArrayOf(0, 220, 120, 220),
                        -1
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(400)
            }
        } catch (_: Throwable) {
        }
    }

    private fun playModernChime() {
        if (!isAlertRinging) return
        Thread {
            try {
                if (!isAlertRinging) return@Thread
                releaseCurrentAudioTrack()

                val sampleRate = 44100
                val notesHz = listOf(523.25, 659.25, 783.99, 987.77)
                val noteDurationSec = 0.16
                val gapDurationSec = 0.04
                val samplesPerNote = (sampleRate * noteDurationSec).toInt()
                val samplesPerGap = (sampleRate * gapDurationSec).toInt()
                val totalSamples = notesHz.size * (samplesPerNote + samplesPerGap)

                val pcmData = ShortArray(totalSamples)
                var index = 0

                for (freq in notesHz) {
                    for (i in 0 until samplesPerNote) {
                        val t = i.toDouble() / sampleRate
                        val progress = i.toDouble() / samplesPerNote
                        val envelope = when {
                            progress < 0.12 -> progress / 0.12
                            progress > 0.70 -> ((1.0 - progress) / 0.30).coerceAtLeast(0.0)
                            else -> 1.0
                        }
                        val wave = sin(2.0 * PI * freq * t) + 0.25 * sin(4.0 * PI * freq * t)
                        val amplitude = (wave * envelope * 0.45 * Short.MAX_VALUE).toInt()
                        if (index < pcmData.size) {
                            pcmData[index++] = amplitude.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        }
                    }
                    for (g in 0 until samplesPerGap) {
                        if (index < pcmData.size) {
                            pcmData[index++] = 0
                        }
                    }
                }

                val minBufferSize = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(pcmData.size * 2)

                val track = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(minBufferSize)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build()
                } else {
                    @Suppress("DEPRECATION")
                    AudioTrack(
                        AudioManager.STREAM_ALARM,
                        sampleRate,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBufferSize,
                        AudioTrack.MODE_STATIC
                    )
                }

                currentAudioTrack = track
                if (!isAlertRinging) {
                    releaseCurrentAudioTrack()
                    return@Thread
                }

                track.write(pcmData, 0, pcmData.size)
                track.play()
                Thread.sleep(((totalSamples * 1000L) / sampleRate) + 120L)
                releaseCurrentAudioTrack()
            } catch (_: Throwable) {
                releaseCurrentAudioTrack()
            }
        }.start()
    }

    private fun checkNewOrdersInBackground() {
        if (isCheckingOrders) return
        isCheckingOrders = true
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val url = URL("$BASE_URL$ORDERS_ENDPOINT?api_key=$API_KEY&include_all=1")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 7000
                    readTimeout = 7000
                    setRequestProperty("Accept", "application/json")
                }

                if (conn.responseCode !in 200..299) return@Thread
                val raw = BufferedReader(InputStreamReader(conn.inputStream, "UTF-8")).use { it.readText() }.trim()
                if (!raw.startsWith("{") && !raw.startsWith("[")) return@Thread

                val array: JSONArray = if (raw.startsWith("[")) {
                    JSONArray(raw)
                } else {
                    val root = JSONObject(raw)
                    when {
                        root.has("orders") && root.get("orders") is JSONArray -> root.getJSONArray("orders")
                        root.has("data") && root.get("data") is JSONArray -> root.getJSONArray("data")
                        else -> JSONArray()
                    }
                }

                val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val activityPrefs = getSharedPreferences(ACTIVITY_PREFS_NAME, Context.MODE_PRIVATE)
                val notified = prefs.getStringSet(KEY_NOTIFIED_IDS, emptySet())?.toMutableSet() ?: mutableSetOf()
                val activityNotified = activityPrefs.getStringSet(KEY_ACTIVITY_NOTIFIED_IDS, emptySet()).orEmpty()
                val activeAlertableIds = mutableSetOf<String>()

                var newestOrderRef = ""
                var newestCustomer = ""
                var newestIsReservation = false
                var foundBrandNew = false

                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id", obj.optString("order_id", "")).trim()
                    if (id.isEmpty()) continue

                    val status = obj.optString("status", obj.optString("order_status", "pending"))
                        .lowercase(Locale.ROOT).trim()
                    val isReservation = detectReservationFromJson(obj)

                    if (isAlertableJsonObject(obj, status, isReservation)) {
                        activeAlertableIds.add(id)
                        if (id !in notified && id !in activityNotified) {
                            notified.add(id)
                            foundBrandNew = true
                            newestOrderRef = obj.optString("order_number", obj.optString("display_number", id)).trim()
                            newestCustomer = obj.optString("customer_name", obj.optString("name", "زبون")).trim()
                            newestIsReservation = isReservation
                        } else if (id in activityNotified) {
                            notified.add(id)
                        }
                    }
                }

                notified.retainAll(activeAlertableIds)
                prefs.edit().putStringSet(KEY_NOTIFIED_IDS, notified).apply()

                handler.post {
                    if (foundBrandNew) {
                        startRingingAlert(newestOrderRef, newestCustomer, newestIsReservation)
                    } else if (activeAlertableIds.isEmpty() && isAlertRinging) {
                        stopRingingAlert()
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
                isCheckingOrders = false
            }
        }.start()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val monitorChannel = NotificationChannel(
            CHANNEL_MONITOR_ID,
            "مراقبة طلبات فريش فرايز",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "إبقاء استقبال الطلبات والحجوزات نشطاً في الخلفية"
            setShowBadge(false)
        }

        val alertChannel = NotificationChannel(
            CHANNEL_ALERT_ID,
            "تنبيه طلب أو حجز جديد - فريش فرايز",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "رنين وتنبيه فوري عند وصول طلب أو حجز جديد"
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        nm.createNotificationChannel(monitorChannel)
        nm.createNotificationChannel(alertChannel)
    }

    private fun buildMonitorNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_MONITOR_ID)
            .setContentTitle("فريش فرايز - استقبال الطلبات والحجوزات")
            .setContentText("مراقبة الطلبات والحجوزات الجديدة مفعّلة في الخلفية")
            .setSmallIcon(R.drawable.logo)
            .setContentIntent(pendingOpen)
            .setOngoing(true)
            .build()
    }

    private fun updateAlertNotification(orderRef: String, customerName: String, isReservation: Boolean) {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("stop_alarm_from_notification", true)
        }
        val pendingOpen = PendingIntent.getActivity(
            this,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, OrderAlertService::class.java).apply {
            action = ACTION_STOP_ALERT
        }
        val pendingStop = PendingIntent.getService(
            this,
            11,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prefixLabel = if (isReservation) "حجز جديد" else "طلب جديد"
        val title = if (orderRef.isNotBlank()) "$prefixLabel #$orderRef" else "$prefixLabel في فريش فرايز!"
        val text = if (customerName.isNotBlank()) {
            "زبون: $customerName — اضغط للفتح"
        } else if (isReservation) {
            "يوجد حجز جديد بانتظار المتابعة"
        } else {
            "يوجد طلب جديد بانتظار الموافقة"
        }

        val notification = NotificationCompat.Builder(this, CHANNEL_ALERT_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.logo)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(pendingOpen)
            .addAction(0, "إيقاف الرنين", pendingStop)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(ALERT_NOTIFICATION_ID, notification)
    }
}
