package com.freshfriesiq.orders

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sin

enum class OrderFilterTab {
    ACTIVE,
    COMPLETED
}

data class DriverOverride(
    val driverId: Int,
    val driverName: String,
    val driverPhone: String,
    val vehicleType: String,
    val driverLat: String,
    val driverLng: String,
    val dispatchStatus: String,
    val expiresAtMs: Long
)

data class OrderItem(
    val id: String,
    val displayNumber: String,
    val customerName: String,
    val phone: String,
    val total: String,
    val details: String,
    val status: String = "pending",
    val orderDateTime: String = "",
    val acceptedAt: String = "",
    val completedAt: String = "",
    val latitude: String = "",
    val longitude: String = "",
    val locationUrl: String = "",
    val dispatchStatus: String = "",
    val driverAssigned: Boolean = false,
    val driverId: Int = 0,
    val driverName: String = "",
    val driverPhone: String = "",
    val vehicleType: String = "",
    val driverLat: String = "",
    val driverLng: String = "",
    val isInsulated: Int = 1,
    val itemsSubtotal: Long? = null,
    val couponDiscount: Long? = null,
    val couponCode: String = "",
    val deliveryFee: Long? = null,
    val finalTotalAmount: Long? = null,
    val trackingCode: String = "",
    val searchRadiusKm: Int = 1,
    val orderType: String = "",
    val customerNotes: String = "",
    val customerAddress: String = ""
)

object OrderTextParser {
    data class ParsedAddressAndNotes(
        val address: String,
        val notes: String
    )

    private val addressPrefixes = listOf(
        "العنوان التفصيلي", "العنوان", "عنوان",
        "أقرب نقطة دالة", "اقرب نقطة دالة", "نقطة دالة",
        "المنطقة", "منطقة", "الشارع", "شارع", "أقرب شارع", "اقرب شارع",
        "المحافظة", "محافظة", "الحي", "حي"
    )

    private val notePrefixes = listOf(
        "ملاحظات إضافية (اختياري)", "ملاحظات اضافية (اختياري)",
        "ملاحظات إضافية", "ملاحظات اضافية", "ملاحظات", "ملاحظة"
    )

    private val iraqiGeoHints = listOf(
        "محافظة", "النجف", "الكوفة", "السهيلية", "كربلاء", "بغداد", "البصرة", "حي ", "شارع "
    )

    fun isPlaceholderNote(text: String): Boolean {
        val t = text.trim().lowercase(Locale.ROOT)
        return t.isEmpty() ||
            t == "ملاحظات إضافية حول الطلب أو الحجز" ||
            t == "ملاحظات اضافية حول الطلب او الحجز" ||
            t == "لا يوجد" ||
            t == "لا توجد" ||
            t == "-"
    }

    private fun stripOrderTypeTag(segment: String): String {
        return segment
            .replace(Regex("""\[?\s*نوع الطلب\s*[:：]\s*[^\]]+\]?"""), "")
            .trim()
    }

    fun parse(rawNotes: String, rawDetails: String, explicitAddress: String = ""): ParsedAddressAndNotes {
        val addressParts = linkedSetOf<String>()
        val noteParts = linkedSetOf<String>()

        if (explicitAddress.isNotBlank()) {
            addressParts.add(explicitAddress.trim())
        }

        val sources = buildList {
            if (rawNotes.isNotBlank()) add(rawNotes)
            for (line in rawDetails.lines()) {
                val t = line.trim()
                if (t.isNotEmpty() && (t.contains("|") || t.contains("｜") || startsWithKnownPrefix(t))) {
                    add(t)
                }
            }
        }

        for (src in sources) {
            val segments = src.split("|", "｜")
            for (rawSeg in segments) {
                val seg = stripOrderTypeTag(rawSeg.trim())
                if (seg.isEmpty()) continue

                val lower = seg.lowercase(Locale.ROOT)
                val matchedAddrPrefix = addressPrefixes.firstOrNull { p ->
                    val pl = p.lowercase(Locale.ROOT)
                    lower.startsWith("$pl:") || lower.startsWith("$pl :") || lower.startsWith("$pl：")
                }

                if (matchedAddrPrefix != null) {
                    val valAddr = seg.substringAfter(":", "").substringAfter("：", "").trim()
                    if (valAddr.isNotEmpty()) addressParts.add(valAddr)
                    continue
                }

                val matchedNotePrefix = notePrefixes.firstOrNull { p ->
                    val pl = p.lowercase(Locale.ROOT)
                    lower.startsWith("$pl:") || lower.startsWith("$pl :") || lower.startsWith("$pl：")
                }

                if (matchedNotePrefix != null) {
                    val valNote = seg.substringAfter(":", "").substringAfter("：", "").trim()
                    if (!isPlaceholderNote(valNote)) {
                        if (iraqiGeoHints.any { h -> valNote.contains(h, ignoreCase = true) }) {
                            addressParts.add(valNote)
                        } else {
                            noteParts.add(valNote)
                        }
                    }
                    continue
                }

                if (
                    !lower.startsWith("http") &&
                    !lower.startsWith("الهاتف") &&
                    !lower.startsWith("حساب الطلبات") &&
                    !lower.startsWith("الخصم") &&
                    !lower.startsWith("أجرة التوصيل") &&
                    !lower.startsWith("المجموع النهائي") &&
                    !isPlaceholderNote(seg)
                ) {
                    if (iraqiGeoHints.any { h -> seg.contains(h, ignoreCase = true) }) {
                        addressParts.add(seg)
                    } else {
                        noteParts.add(seg)
                    }
                }
            }
        }

        return ParsedAddressAndNotes(
            address = addressParts.joinToString(" - ").trim(),
            notes = noteParts.joinToString("، ").trim()
        )
    }

    fun isMergedAddressOrNoteLine(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty()) return false
        if (t.contains("|") || t.contains("｜")) return true
        return startsWithKnownPrefix(t)
    }

    private fun startsWithKnownPrefix(line: String): Boolean {
        val lower = line.lowercase(Locale.ROOT)
        return (addressPrefixes + notePrefixes).any { p ->
            val pl = p.lowercase(Locale.ROOT)
            lower.startsWith("$pl:") || lower.startsWith("$pl :") || lower.startsWith("$pl：")
        }
    }
}

object OrderStatusHelper {
    private val completedStatuses = setOf(
        "completed", "done", "delivered", "finished", "fulfilled"
    )
    private val cancelledStatuses = setOf(
        "cancelled", "canceled", "rejected", "refused"
    )
    private val reservationKeywords = setOf(
        "reservation", "booking", "book", "pickup", "pick_up", "takeaway", "take_away", "dine_in", "حجز"
    )

    fun normalize(status: String): String = status.lowercase(Locale.ROOT).trim()

    fun isReservation(order: OrderItem): Boolean {
        val rawType = normalize(order.orderType)
        if (rawType.isNotEmpty() && reservationKeywords.any { rawType == it || rawType.contains(it) }) {
            return true
        }
        val detailsNorm = normalize(order.details)
        if (
            detailsNorm.contains("نوع الطلب: حجز") ||
            detailsNorm.contains("نوع الطلب : حجز") ||
            detailsNorm.contains("نوع الطلب：حجز") ||
            detailsNorm.contains("[نوع الطلب: حجز]") ||
            detailsNorm.contains("حجز") ||
            detailsNorm.contains("reservation")
        ) {
            return true
        }
        return false
    }

    fun isPreparing(status: String): Boolean =
        normalize(status) in setOf("accepted", "confirmed", "preparing", "cooking")

    fun isReady(status: String): Boolean =
        normalize(status) in setOf("ready", "ready_waiting_driver")

    fun isPickedUpOrDelivery(status: String): Boolean =
        normalize(status) in setOf("picked_up", "handed_to_driver", "out_for_delivery", "on_the_way")

    fun isCompleted(status: String): Boolean =
        normalize(status) in completedStatuses

    fun isCancelled(status: String): Boolean =
        normalize(status) in cancelledStatuses

    fun isTerminal(status: String): Boolean =
        isCompleted(status) || isCancelled(status)

    fun shouldAlertForOrder(order: OrderItem, locallyCompletedIds: Set<String>): Boolean {
        if (order.id in locallyCompletedIds) return false
        if (isTerminal(order.status) || order.completedAt.isNotBlank()) return false
        val norm = normalize(order.status)
        if (norm in setOf("pending", "new", "waiting")) return true
        if (isReservation(order) && norm in setOf("preparing", "accepted", "confirmed", "cooking", "reserved", "booked")) {
            return true
        }
        return false
    }
}

object OrderBillingHelper {

    fun parseAmount(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.replace(",", "")
            .replace("٬", "")
            .replace("٫", ".")
        val match = Regex("""-?\d+(?:\.\d+)?""").find(cleaned) ?: return null
        val num = match.value.toDoubleOrNull() ?: return null
        return num.roundToLong()
    }

    fun formatIqd(amount: Long): String {
        val nf = NumberFormat.getNumberInstance(Locale.US)
        return "${nf.format(amount)} د.ع"
    }

    private fun extractNumberFromLines(lines: List<String>, prefixes: List<String>): Long? {
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val matched = prefixes.any { p ->
                line.startsWith("$p:") || line.startsWith("$p :") || line.startsWith("$p：") || line.contains("$p:")
            }
            if (matched) {
                val afterColon = line.substringAfter(":", "").substringAfter("：", "").trim()
                val parsed = parseAmount(afterColon) ?: parseAmount(line)
                if (parsed != null) return parsed
            }
        }
        return null
    }

    private fun sumItemsFromJsonIfPresent(details: String): Long? {
        val trimmed = details.trim()
        if (!trimmed.startsWith("[") && !trimmed.startsWith("{")) return null
        return try {
            val arr = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                JSONObject(trimmed).optJSONArray("items") ?: return null
            }
            var sum = 0L
            var found = false
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val qty = item.optInt("quantity", 1).coerceAtLeast(1)
                val unitPrice = item.optDouble("price", 0.0)
                val lineTotal = if (item.has("total") && !item.isNull("total")) {
                    item.optDouble("total", unitPrice * qty)
                } else {
                    unitPrice * qty
                }
                sum += lineTotal.roundToLong()
                found = true
            }
            if (found && sum > 0L) sum else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun sumItemsFromDetails(details: String): Long? {
        sumItemsFromJsonIfPresent(details)?.let { return it }

        var sum = 0L
        var foundAny = false
        for (rawLine in details.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("🥤") || line.contains("المشروب:")) {
                val drinkPrice = Regex("""\(([+-]?\d[\d,]*(?:\.\d+)?)\s*دينار\)""").find(line)?.groupValues?.get(1)
                val p = parseAmount(drinkPrice)
                if (p != null) {
                    sum += p
                    foundAny = true
                }
                continue
            }
            val itemPriceMatch = Regex("""×\s*\d+\s*[-–—]\s*([\d,]+(?:\.\d+)?)""").find(line)
                ?: Regex("""\(\s*([\d,]+(?:\.\d+)?)\s*د\.?ع?\)""").find(line)
            if (itemPriceMatch != null) {
                val p = parseAmount(itemPriceMatch.groupValues[1])
                if (p != null) {
                    sum += p
                    foundAny = true
                }
            }
        }
        return if (foundAny && sum > 0L) sum else null
    }

    data class ComputedBilling(
        val itemsSubtotal: Long,
        val discountAmount: Long,
        val netItemsAmount: Long,
        val deliveryFee: Long,
        val finalTotal: Long,
        val couponCode: String
    )

    fun computeBilling(order: OrderItem): ComputedBilling {
        val isReservation = OrderStatusHelper.isReservation(order)
        val lines = order.details.lines()

        val parsedDiscount = (order.couponDiscount
            ?: extractNumberFromLines(lines, listOf("الخصم", "خصم الكوبون", "قيمة الخصم"))
            ?: 0L).coerceAtLeast(0L)

        val parsedDelivery = if (isReservation) {
            0L
        } else {
            (order.deliveryFee
                ?: extractNumberFromLines(lines, listOf("أجرة التوصيل", "اجرة التوصيل", "التوصيل", "كروة التوصيل", "الكروة"))
                ?: 0L).coerceAtLeast(0L)
        }

        val explicitSubtotal = order.itemsSubtotal
            ?: extractNumberFromLines(lines, listOf("قيمة الطلب (الأصناف)", "قيمة الطلب", "مجموع الأصناف", "مجموع الاصناف", "المجموع الفرعي"))

        val summedItems = sumItemsFromDetails(order.details)

        val parsedFinalFromField = order.finalTotalAmount
            ?: extractNumberFromLines(lines, listOf("المجموع النهائي", "الإجمالي النهائي", "الاجمالي النهائي"))
            ?: parseAmount(order.total)
            ?: 0L

        val rawSubtotal = when {
            explicitSubtotal != null && explicitSubtotal > 0L -> explicitSubtotal
            summedItems != null && summedItems > 0L -> summedItems
            parsedFinalFromField > 0L -> max(0L, parsedFinalFromField - parsedDelivery + parsedDiscount)
            else -> 0L
        }

        val effectiveDiscount = parsedDiscount.coerceAtMost(rawSubtotal)
        val netItems = max(0L, rawSubtotal - effectiveDiscount)
        val computedWithDelivery = max(0L, netItems + parsedDelivery)

        val finalTotal = if (isReservation) {
            netItems
        } else {
            when {
                parsedDelivery > 0L && parsedFinalFromField < computedWithDelivery -> computedWithDelivery
                parsedFinalFromField > 0L -> parsedFinalFromField
                else -> computedWithDelivery
            }
        }

        return ComputedBilling(
            itemsSubtotal = rawSubtotal,
            discountAmount = effectiveDiscount,
            netItemsAmount = netItems,
            deliveryFee = parsedDelivery,
            finalTotal = finalTotal,
            couponCode = order.couponCode
        )
    }
}

class MainActivity : AppCompatActivity() {

    private val baseUrl = "https://freshfriesiq.com"
    private val ordersEndpoint = "/home/api_get_pending_orders.php"
    private val updateOrderEndpoint = "/home/api_update_order.php"
    private val assignDriverUrl = "https://tawsila-iq.com/api_assign_driver.php"
    private val apiKey = "speedlink147147"
    private val defaultStoreId = "44"
    private val pollIntervalMs = 6000L
    private val zoneExpandIntervalMs = 30000L
    private val maxSearchRadiusKm = 15

    private val prefsName = "freshfries_activity_alert_prefs"
    private val keyNotifiedIds = "activity_notified_order_ids"
    private val notifiedOrderIds = mutableSetOf<String>()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val allOrders = mutableListOf<OrderItem>()
    private val displayedOrders = mutableListOf<OrderItem>()
    private var adapter: OrdersAdapter? = null
    private var currentTab = OrderFilterTab.ACTIVE

    private val activeSearchRadiusByOrder = mutableMapOf<String, Int>()
    private val activeSearchRunnables = mutableMapOf<String, Runnable>()
    private val locallyCompletedIds = mutableSetOf<String>()
    private val recentStatusOverrides = mutableMapOf<String, Pair<String, Long>>()
    private val recentDriverOverrides = mutableMapOf<String, DriverOverride>()
    private val inFlightStatusUpdates = mutableSetOf<String>()

    private var tvStatus: TextView? = null
    private var btnStopAlarm: Button? = null
    private var btnTabActive: Button? = null
    private var btnTabCompleted: Button? = null
    private var rvOrders: RecyclerView? = null

    private var mediaPlayer: MediaPlayer? = null
    @Volatile
    private var activeAudioTrack: AudioTrack? = null
    @Volatile
    private var isAlarmPlaying = false
    private var knownPendingIds = setOf<String>()
    private var consecutiveFetchErrors = 0

    @Volatile
    private var isFetching = false

    private val alarmRepeatRunnable = object : Runnable {
        override fun run() {
            if (!isAlarmPlaying || isFinishing || isDestroyed) return
            playModernChimeTone()
            vibrateForNewOrder()
            mainHandler.postDelayed(this, 3500L)
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            try {
                fetchPendingOrders()
            } catch (t: Throwable) {
                tvStatus?.text = "خطأ في المؤقت: ${t.message}"
            } finally {
                if (!isFinishing && !isDestroyed) {
                    mainHandler.postDelayed(this, pollIntervalMs)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            setContentView(R.layout.activity_main)

            tvStatus = findViewById(R.id.tvStatus)
            btnStopAlarm = findViewById(R.id.btnStopAlarm)
            btnTabActive = findViewById(R.id.btnTabActive)
            btnTabCompleted = findViewById(R.id.btnTabCompleted)
            rvOrders = findViewById(R.id.rvOrders)

            btnTabActive?.setOnClickListener { switchTab(OrderFilterTab.ACTIVE) }
            btnTabCompleted?.setOnClickListener { switchTab(OrderFilterTab.COMPLETED) }

            val ordersAdapter = OrdersAdapter(
                orders = displayedOrders,
                onViewClick = { order -> showOrderDialog(order) },
                onWhatsAppClick = { order -> openWhatsAppChat(order) },
                onConfirmClick = { order -> updateOrderStatus(order.id, "preparing") },
                onReadyClick = { order -> updateOrderStatus(order.id, "ready") },
                onCompleteClick = { order -> handleCompleteButtonAction(order) },
                onCancelClick = { order -> updateOrderStatus(order.id, "cancelled") },
                onAssignDriverClick = { order -> startNearestDriverDispatch(order) },
                onCancelDriverSearchClick = { order -> cancelDriverSearch(order) },
                onPrintClick = { order -> printThermalReceipt(order) }
            )
            adapter = ordersAdapter

            rvOrders?.layoutManager = LinearLayoutManager(this)
            rvOrders?.adapter = ordersAdapter

            btnStopAlarm?.visibility = View.GONE
            btnStopAlarm?.setOnClickListener {
                stopContinuousAlarm()
            }

            requestNotificationPermissionIfNeeded()
            loadNotifiedOrderIds()
            startBackgroundOrderMonitorService()

            if (intent?.getBooleanExtra("stop_alarm_from_notification", false) == true) {
                stopContinuousAlarm()
            }

            updateTabUiState()
            tvStatus?.text = "جاري الاتصال بالسيرفر..."
        } catch (t: Throwable) {
            Toast.makeText(this, "خطأ في تشغيل التطبيق: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun handleCompleteButtonAction(order: OrderItem) {
        val isRes = OrderStatusHelper.isReservation(order)
        val hasAssignedDriver = !isRes && isOrderAcceptedByDriver(order)

        if (!isRes && hasAssignedDriver) {
            updateOrderStatus(
                orderId = order.id,
                newStatus = "picked_up",
                isExternalCourier = false,
                completeInAppOnly = true
            )
        } else {
            updateOrderStatus(
                orderId = order.id,
                newStatus = "completed",
                isExternalCourier = !isRes,
                completeInAppOnly = false
            )
        }
    }

    private fun isLocallyCompletedForRestaurant(order: OrderItem): Boolean {
        if (order.id in locallyCompletedIds) return true
        val isRes = OrderStatusHelper.isReservation(order)
        val hasAssignedDriver = !isRes && isOrderAcceptedByDriver(order)
        if (!isRes && hasAssignedDriver && OrderStatusHelper.isPickedUpOrDelivery(order.status) && order.completedAt.isNotBlank()) {
            return true
        }
        return OrderStatusHelper.isCompleted(order.status)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra("stop_alarm_from_notification", false)) {
            stopContinuousAlarm()
        }
    }

    override fun onResume() {
        super.onResume()
        try {
            loadNotifiedOrderIds()
            mainHandler.removeCallbacks(pollRunnable)
            mainHandler.postDelayed(pollRunnable, 800L)
        } catch (t: Throwable) {
            tvStatus?.text = "خطأ عند استئناف التطبيق: ${t.message}"
        }
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(pollRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAllDriverSearches()
        stopContinuousAlarm()
        adapter?.stopTicker()
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    2026
                )
            }
        }
    }

    private fun loadNotifiedOrderIds() {
        val prefs = getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        notifiedOrderIds.clear()
        notifiedOrderIds.addAll(prefs.getStringSet(keyNotifiedIds, emptySet()).orEmpty())
    }

    private fun saveNotifiedOrderIds() {
        getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(keyNotifiedIds, notifiedOrderIds.toSet())
            .apply()
    }

    private fun startBackgroundOrderMonitorService() {
        try {
            val intent = Intent(this, OrderAlertService::class.java).apply {
                action = OrderAlertService.ACTION_START_MONITOR
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(this, intent)
            } else {
                startService(intent)
            }
        } catch (_: Throwable) {
        }
    }

    private fun triggerBackgroundAlert(order: OrderItem?) {
        try {
            val intent = Intent(this, OrderAlertService::class.java).apply {
                action = OrderAlertService.ACTION_TRIGGER_ALERT
                putExtra("order_ref", order?.displayNumber.orEmpty())
                putExtra("customer_name", order?.customerName.orEmpty())
                putExtra("is_reservation", order?.let { OrderStatusHelper.isReservation(it) } ?: false)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(this, intent)
            } else {
                startService(intent)
            }
        } catch (_: Throwable) {
        }
    }

    private fun stopBackgroundAlert() {
        try {
            val intent = Intent(this, OrderAlertService::class.java).apply {
                action = OrderAlertService.ACTION_STOP_ALERT
            }
            startService(intent)
        } catch (_: Throwable) {
        }
    }

    private fun vibrateForNewOrder() {
        try {
            @Suppress("DEPRECATION")
            val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 200, 100, 200), -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(350)
            }
        } catch (_: Throwable) {
        }
    }

    private fun releaseActiveAudioTrack() {
        try {
            activeAudioTrack?.let { track ->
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
            activeAudioTrack = null
        }
    }

    private fun playModernChimeTone() {
        if (!isAlarmPlaying) return
        Thread {
            try {
                if (!isAlarmPlaying) return@Thread
                releaseActiveAudioTrack()

                val sampleRate = 44100
                val notesHz = listOf(523.25, 659.25, 783.99, 987.77)
                val noteSamples = (sampleRate * 0.16).toInt()
                val gapSamples = (sampleRate * 0.04).toInt()
                val totalSamples = notesHz.size * (noteSamples + gapSamples)
                val pcm = ShortArray(totalSamples)
                var idx = 0

                for (freq in notesHz) {
                    for (i in 0 until noteSamples) {
                        val t = i.toDouble() / sampleRate
                        val p = i.toDouble() / noteSamples
                        val env = when {
                            p < 0.12 -> p / 0.12
                            p > 0.70 -> ((1.0 - p) / 0.30).coerceAtLeast(0.0)
                            else -> 1.0
                        }
                        val sample = ((sin(2.0 * PI * freq * t) + 0.25 * sin(4.0 * PI * freq * t)) * env * 0.45 * Short.MAX_VALUE).toInt()
                        if (idx < pcm.size) pcm[idx++] = sample.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    }
                    for (g in 0 until gapSamples) {
                        if (idx < pcm.size) pcm[idx++] = 0
                    }
                }

                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(pcm.size * 2)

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
                        .setBufferSizeInBytes(minBuf)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build()
                } else {
                    @Suppress("DEPRECATION")
                    AudioTrack(
                        AudioManager.STREAM_ALARM,
                        sampleRate,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf,
                        AudioTrack.MODE_STATIC
                    )
                }

                activeAudioTrack = track
                if (!isAlarmPlaying) {
                    releaseActiveAudioTrack()
                    return@Thread
                }

                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(((totalSamples * 1000L) / sampleRate) + 120L)
                releaseActiveAudioTrack()
            } catch (_: Throwable) {
                releaseActiveAudioTrack()
            }
        }.start()
    }

    private fun startContinuousAlarm(latestOrder: OrderItem? = null) {
        if (!isAlarmPlaying) {
            isAlarmPlaying = true
            btnStopAlarm?.visibility = View.VISIBLE
            mainHandler.removeCallbacks(alarmRepeatRunnable)
            mainHandler.post(alarmRepeatRunnable)
        }
        triggerBackgroundAlert(latestOrder)
    }

    private fun stopContinuousAlarm() {
        isAlarmPlaying = false
        mainHandler.removeCallbacks(alarmRepeatRunnable)
        releaseActiveAudioTrack()
        try {
            mediaPlayer?.let { mp ->
                if (mp.isPlaying) mp.stop()
                mp.reset()
                mp.release()
            }
        } catch (_: Throwable) {
        } finally {
            mediaPlayer = null
            btnStopAlarm?.visibility = View.GONE
        }
        stopBackgroundAlert()
    }

    private fun isOrderAcceptedByDriver(order: OrderItem): Boolean {
        if (OrderStatusHelper.isReservation(order)) return false
        val cleanName = order.driverName.trim()
        val cleanPhone = order.driverPhone.trim()
        val invalid = setOf(
            "none", "null", "n/a", "na", "undefined", "0",
            "driver", "courier", "assigned driver", "external courier", "no driver",
            "سائق", "مندوب", "سائق معين", "سائق معيّن", "تم تعيين سائق", "تعيين سائق",
            "مندوب freshfries", "مندوب فريش فرايز", "سائق freshfries", "سائق فريش فرايز",
            "freshfries", "فريش فرايز", "فرش فرايز",
            "بدون سائق", "لا يوجد سائق", "غير محدد", "توصيل خارجي", "مندوب خارجي"
        )
        val hasName = cleanName.isNotEmpty() && cleanName.lowercase(Locale.ROOT) !in invalid
        val hasPhone = cleanPhone.isNotEmpty() && cleanPhone.lowercase(Locale.ROOT) !in invalid
        return hasName || hasPhone || order.driverId > 0
    }

    private fun cancelDriverSearch(order: OrderItem) {
        stopDriverSearchForOrder(order.id)
        recentDriverOverrides.remove(order.id)

        val idx = allOrders.indexOfFirst { it.id == order.id }
        if (idx != -1) {
            allOrders[idx] = allOrders[idx].copy(
                dispatchStatus = if (OrderStatusHelper.isReady(allOrders[idx].status)) "ready" else "",
                driverAssigned = false,
                driverId = 0,
                driverName = "",
                driverPhone = "",
                searchRadiusKm = 1
            )
            refreshDisplayedOrders()
        }
        Toast.makeText(this, "تم إلغاء البحث عن سائق للطلب #${order.displayNumber}", Toast.LENGTH_SHORT).show()

        Thread {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(assignDriverUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                }
                val body = "api_key=" + URLEncoder.encode(apiKey, "UTF-8") +
                    "&mode=cancel_search" +
                    "&store_id=" + URLEncoder.encode(defaultStoreId, "UTF-8") +
                    "&order_id=" + URLEncoder.encode(order.id, "UTF-8")
                OutputStreamWriter(conn.outputStream, "UTF-8").use { it.write(body); it.flush() }
                conn.responseCode
            } catch (_: Throwable) {
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }.start()
    }

    private fun stopDriverSearchForOrder(orderId: String) {
        activeSearchRunnables.remove(orderId)?.let { mainHandler.removeCallbacks(it) }
        activeSearchRadiusByOrder.remove(orderId)
    }

    private fun stopAllDriverSearches() {
        activeSearchRunnables.values.forEach { mainHandler.removeCallbacks(it) }
        activeSearchRunnables.clear()
        activeSearchRadiusByOrder.clear()
    }

    private fun startNearestDriverDispatch(order: OrderItem) {
        if (isFinishing || isDestroyed) return
        if (OrderStatusHelper.isReservation(order) || OrderStatusHelper.isTerminal(order.status) || order.id in locallyCompletedIds) {
            stopDriverSearchForOrder(order.id)
            return
        }
        stopDriverSearchForOrder(order.id)

        val initialRadius = 1
        activeSearchRadiusByOrder[order.id] = initialRadius
        updateOrderSearchState(order.id, initialRadius, "searching")
        Toast.makeText(this, "جاري البحث عن اقرب سائق (نطاق 1 كم)...", Toast.LENGTH_SHORT).show()

        dispatchToNearestInZone(order, initialRadius)

        val expandRunnable = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                val currentOrder = allOrders.find { it.id == order.id } ?: return
                if (
                    currentOrder.id in locallyCompletedIds ||
                    OrderStatusHelper.isReservation(currentOrder) ||
                    isOrderAcceptedByDriver(currentOrder) ||
                    OrderStatusHelper.isTerminal(currentOrder.status)
                ) {
                    stopDriverSearchForOrder(order.id)
                    return
                }

                val prevRadius = activeSearchRadiusByOrder[order.id] ?: 1
                if (prevRadius < maxSearchRadiusKm) {
                    val nextRadius = prevRadius + 1
                    activeSearchRadiusByOrder[order.id] = nextRadius
                    updateOrderSearchState(order.id, nextRadius, "searching")
                    dispatchToNearestInZone(currentOrder, nextRadius)
                    mainHandler.postDelayed(this, zoneExpandIntervalMs)
                } else {
                    stopDriverSearchForOrder(order.id)
                }
            }
        }

        activeSearchRunnables[order.id] = expandRunnable
        mainHandler.postDelayed(expandRunnable, zoneExpandIntervalMs)
    }

    private fun updateOrderSearchState(orderId: String, radiusKm: Int, dispatchStatus: String) {
        val idx = allOrders.indexOfFirst { it.id == orderId }
        if (idx != -1 && !OrderStatusHelper.isReservation(allOrders[idx])) {
            allOrders[idx] = allOrders[idx].copy(
                dispatchStatus = dispatchStatus,
                searchRadiusKm = radiusKm
            )
            refreshDisplayedOrders()
        }
    }

    private fun dispatchToNearestInZone(order: OrderItem, radiusKm: Int) {
        if (OrderStatusHelper.isReservation(order)) return
        Thread {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(assignDriverUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 12000
                    readTimeout = 15000
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                }

                val billing = OrderBillingHelper.computeBilling(order)
                val parsedAddr = OrderTextParser.parse(
                    rawNotes = order.customerNotes,
                    rawDetails = order.details,
                    explicitAddress = order.customerAddress
                )

                val postData = buildString {
                    append("api_key=").append(URLEncoder.encode(apiKey, "UTF-8"))
                    append("&mode=").append(URLEncoder.encode("search_zone", "UTF-8"))
                    append("&store_id=").append(URLEncoder.encode(defaultStoreId, "UTF-8"))
                    append("&order_id=").append(URLEncoder.encode(order.id, "UTF-8"))
                    append("&order_ref=").append(URLEncoder.encode(order.displayNumber, "UTF-8"))
                    append("&customer_name=").append(URLEncoder.encode(order.customerName, "UTF-8"))
                    append("&customer_phone=").append(URLEncoder.encode(order.phone, "UTF-8"))
                    if (parsedAddr.address.isNotBlank()) {
                        append("&customer_address=").append(URLEncoder.encode(parsedAddr.address, "UTF-8"))
                    }
                    if (order.latitude.isNotBlank()) append("&customer_lat=").append(URLEncoder.encode(order.latitude, "UTF-8"))
                    if (order.longitude.isNotBlank()) append("&customer_lng=").append(URLEncoder.encode(order.longitude, "UTF-8"))
                    append("&order_amount=").append(URLEncoder.encode(billing.itemsSubtotal.toString(), "UTF-8"))
                    append("&delivery_fee=").append(URLEncoder.encode(billing.deliveryFee.toString(), "UTF-8"))
                    append("&radius_km=").append(URLEncoder.encode(radiusKm.toString(), "UTF-8"))
                }

                OutputStreamWriter(conn.outputStream, "UTF-8").use { writer ->
                    writer.write(postData)
                    writer.flush()
                }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.let { BufferedReader(InputStreamReader(it, "UTF-8")).use { r -> r.readText() } }.orEmpty()
                val json: JSONObject? = try { JSONObject(body.trim()) } catch (_: Throwable) { null }

                val isAccepted = code in 200..299 &&
                    (json?.optBoolean("ok", false) == true) &&
                    (json?.optBoolean("accepted", false) == true)

                if (isAccepted && json != null) {
                    val dId = json.optInt("driver_id", 0)
                    val dName = json.optString("driver_name", "").trim()
                    val dPhone = json.optString("driver_phone", "").trim()
                    val dVehicle = json.optString("vehicle_type", "").trim()
                    val dLat = json.optString("driver_lat", "").trim()
                    val dLng = json.optString("driver_lng", "").trim()

                    mainHandler.post {
                        if (isFinishing || isDestroyed) return@post
                        stopDriverSearchForOrder(order.id)
                        recentDriverOverrides[order.id] = DriverOverride(
                            driverId = dId,
                            driverName = dName,
                            driverPhone = dPhone,
                            vehicleType = dVehicle,
                            driverLat = dLat,
                            driverLng = dLng,
                            dispatchStatus = "accepted",
                            expiresAtMs = System.currentTimeMillis() + 30_000L
                        )
                        val idx = allOrders.indexOfFirst { it.id == order.id }
                        if (idx != -1 && !OrderStatusHelper.isReservation(allOrders[idx])) {
                            allOrders[idx] = allOrders[idx].copy(
                                driverAssigned = true,
                                driverId = if (dId > 0) dId else allOrders[idx].driverId,
                                driverName = if (dName.isNotBlank()) dName else allOrders[idx].driverName,
                                driverPhone = if (dPhone.isNotBlank()) dPhone else allOrders[idx].driverPhone,
                                vehicleType = if (dVehicle.isNotBlank()) dVehicle else allOrders[idx].vehicleType,
                                driverLat = if (dLat.isNotBlank()) dLat else allOrders[idx].driverLat,
                                driverLng = if (dLng.isNotBlank()) dLng else allOrders[idx].driverLng,
                                dispatchStatus = "accepted"
                            )
                            refreshDisplayedOrders()
                        }
                        if (dName.isNotBlank()) {
                            Toast.makeText(
                                this@MainActivity,
                                "تم تعيين سائق: $dName",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                } else if (code !in 200..299 || json?.optBoolean("ok", false) != true) {
                    val errMsg = json?.optString("error", "")
                        ?.ifBlank { json.optString("message", "") }
                        ?.ifBlank { body.take(100) }
                        ?: "HTTP $code"
                    mainHandler.post {
                        if (!isFinishing && !isDestroyed && radiusKm == 1) {
                            Toast.makeText(
                                this@MainActivity,
                                "استجابة البحث: $errMsg",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    if (!isFinishing && !isDestroyed && radiusKm == 1) {
                        Toast.makeText(
                            this@MainActivity,
                            "خطأ إرسال البحث: ${t.message}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }.start()
    }

    private fun switchTab(tab: OrderFilterTab) {
        currentTab = tab
        updateTabUiState()
        refreshDisplayedOrders()
    }

    private fun updateTabUiState() {
        val activeCount = allOrders.count { !isLocallyCompletedForRestaurant(it) && !OrderStatusHelper.isCancelled(it.status) }
        val completedCount = allOrders.count { isLocallyCompletedForRestaurant(it) }

        btnTabActive?.text = "الطلبات النشطة ($activeCount)"
        btnTabCompleted?.text = "الطلبات المكتملة ($completedCount)"

        if (currentTab == OrderFilterTab.ACTIVE) {
            btnTabActive?.setBackgroundColor(0xFFFFD500.toInt())
            btnTabActive?.setTextColor(0xFF2E0249.toInt())
            btnTabCompleted?.setBackgroundColor(0xFF6D28D9.toInt())
            btnTabCompleted?.setTextColor(0xFFFFFFFF.toInt())
        } else {
            btnTabCompleted?.setBackgroundColor(0xFFFFD500.toInt())
            btnTabCompleted?.setTextColor(0xFF2E0249.toInt())
            btnTabActive?.setBackgroundColor(0xFF6D28D9.toInt())
            btnTabActive?.setTextColor(0xFFFFFFFF.toInt())
        }
    }

    private fun refreshDisplayedOrders() {
        val filtered = when (currentTab) {
            OrderFilterTab.ACTIVE -> allOrders.filter { !isLocallyCompletedForRestaurant(it) && !OrderStatusHelper.isCancelled(it.status) }
            OrderFilterTab.COMPLETED -> allOrders.filter { isLocallyCompletedForRestaurant(it) }
        }
        displayedOrders.clear()
        displayedOrders.addAll(filtered)
        adapter?.notifyDataSetChanged()
    }

    private fun currentBaghdadTimestamp(): String {
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("Asia/Baghdad")
        }.format(Date())
    }

    private fun normalizeIraqPhone(rawPhone: String): String {
        val digitsOnly = rawPhone.filter { it.isDigit() }
        if (digitsOnly.isBlank()) return ""
        return when {
            digitsOnly.startsWith("964") -> digitsOnly
            digitsOnly.startsWith("00964") -> digitsOnly.removePrefix("00")
            digitsOnly.startsWith("0") -> "964" + digitsOnly.removePrefix("0")
            else -> "964$digitsOnly"
        }
    }

    private fun resolveLocationUrl(order: OrderItem): String {
        if (order.locationUrl.isNotBlank() && order.locationUrl.startsWith("http", ignoreCase = true)) {
            return order.locationUrl.trim()
        }
        if (order.latitude.isNotBlank() && order.longitude.isNotBlank()) {
            return "https://www.google.com/maps?q=${order.latitude.trim()},${order.longitude.trim()}"
        }
        val urlMatch = Regex("""https?://(?:www\.)?(?:google\.com/maps|maps\.app\.goo\.gl|goo\.gl/maps)\S*""")
            .find(order.details)
        if (urlMatch != null) {
            return urlMatch.value.trimEnd('.', ',', ')', ']')
        }
        val coordMatch = Regex("""(-?\d{1,2}\.\d{3,})\s*,\s*(-?\d{1,3}\.\d{3,})""")
            .find(order.details)
        if (coordMatch != null) {
            val lat = coordMatch.groupValues[1]
            val lng = coordMatch.groupValues[2]
            return "https://www.google.com/maps?q=$lat,$lng"
        }
        return ""
    }

    private fun resolveDriverTrackUrl(order: OrderItem): String {
        if (OrderStatusHelper.isReservation(order) || OrderStatusHelper.isCompleted(order.status) || !isOrderAcceptedByDriver(order)) return ""
        if (order.driverLat.isNotBlank() && order.driverLng.isNotBlank()) {
            return "https://www.google.com/maps/search/?api=1&query=${order.driverLat.trim()},${order.driverLng.trim()}"
        }
        val query = if (order.driverName.isNotBlank()) {
            Uri.encode("${order.driverName} النجف")
        } else {
            "32.0113690,44.3677650"
        }
        return "https://www.google.com/maps/search/?api=1&query=$query"
    }

    private fun openWhatsAppChat(order: OrderItem) {
        try {
            val waPhone = normalizeIraqPhone(order.phone)
            if (waPhone.isBlank()) {
                Toast.makeText(this, "رقم هاتف الزبون غير متوفر", Toast.LENGTH_SHORT).show()
                return
            }

            val isReservation = OrderStatusHelper.isReservation(order)
            val billing = OrderBillingHelper.computeBilling(order)
            val locUrl = resolveLocationUrl(order)
            val message = buildString {
                append("مرحباً ${order.customerName}،\n")
                append("بخصوص ${if (isReservation) "الحجز" else "طلبك"} رقم #${order.displayNumber} من فريش فرايز.\n")
                if (order.orderDateTime.isNotBlank()) append("الوقت والتاريخ: ${order.orderDateTime}\n")
                append("قيمة الطلب: ${OrderBillingHelper.formatIqd(billing.itemsSubtotal)}\n")
                if (billing.discountAmount > 0L) append("الخصم: -${OrderBillingHelper.formatIqd(billing.discountAmount)}\n")
                if (!isReservation && billing.deliveryFee > 0L) append("أجرة التوصيل: ${OrderBillingHelper.formatIqd(billing.deliveryFee)}\n")
                append("المجموع النهائي: ${OrderBillingHelper.formatIqd(billing.finalTotal)}\n")
                if (!isReservation && locUrl.isNotBlank()) append("موقع التوصيل: $locUrl\n")
                append("نحن بخدمتك.")
            }.trim()

            val encodedMsg = URLEncoder.encode(message, "UTF-8")
            val uri = Uri.parse("https://wa.me/$waPhone?text=$encodedMsg")
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (t: Throwable) {
            Toast.makeText(this, "تعذر فتح واتساب: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun formatOrderDetailsForDisplay(rawDetails: String): String {
        val trimmed = rawDetails.trim()
        if (trimmed.isEmpty()) return ""

        val linesWithoutTypeTag = trimmed.lines()
            .filterNot { line ->
                val l = line.trim().lowercase(Locale.ROOT)
                l == "نوع الطلب: حجز" || l == "نوع الطلب : حجز" || l == "[نوع الطلب: حجز]"
            }
            .joinToString("\n")
            .trim()

        val jsonCandidate = when {
            linesWithoutTypeTag.startsWith("[") || linesWithoutTypeTag.startsWith("{") -> linesWithoutTypeTag
            else -> {
                val idxArr = linesWithoutTypeTag.indexOf('[')
                val idxObj = linesWithoutTypeTag.indexOf('{')
                val startIdx = when {
                    idxArr >= 0 && idxObj >= 0 -> minOf(idxArr, idxObj)
                    idxArr >= 0 -> idxArr
                    idxObj >= 0 -> idxObj
                    else -> -1
                }
                if (startIdx >= 0) linesWithoutTypeTag.substring(startIdx).trim() else null
            }
        }

        if (jsonCandidate != null) {
            try {
                val arr: JSONArray? = when {
                    jsonCandidate.startsWith("[") -> JSONArray(jsonCandidate)
                    jsonCandidate.startsWith("{") -> JSONObject(jsonCandidate).optJSONArray("items")
                    else -> null
                }

                if (arr != null && arr.length() > 0) {
                    val nf = NumberFormat.getNumberInstance(Locale.US)
                    val outLines = mutableListOf<String>()

                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val name = item.optString("name", "عنصر").trim()
                        val qty = item.optInt("quantity", 1).coerceAtLeast(1)
                        val unitPrice = item.optDouble("price", 0.0)
                        val lineTotal = if (item.has("total") && !item.isNull("total")) {
                            item.optDouble("total", unitPrice * qty)
                        } else {
                            unitPrice * qty
                        }

                        outLines.add("• $name × $qty (${nf.format(lineTotal.roundToLong())} د.ع)")

                        val removedArr = item.optJSONArray("removed_components")
                        if (removedArr != null && removedArr.length() > 0) {
                            val removedNames = mutableListOf<String>()
                            for (r in 0 until removedArr.length()) {
                                val remObj = removedArr.opt(r)
                                val rName = when (remObj) {
                                    is JSONObject -> remObj.optString("name", "").trim()
                                    else -> remObj?.toString()?.trim().orEmpty()
                                }
                                if (rName.isNotEmpty()) removedNames.add(rName)
                            }
                            if (removedNames.isNotEmpty()) {
                                outLines.add("   ✗ بدون: ${removedNames.joinToString("، ")}")
                            }
                        }

                        val bevObj = item.optJSONObject("selected_beverage")
                        if (bevObj != null) {
                            val bevName = bevObj.optString("name", "").trim()
                            val bevPrice = bevObj.optDouble("price", 0.0).roundToLong()
                            if (bevName.isNotEmpty()) {
                                val priceNote = when {
                                    bevPrice > 0L -> " (+${nf.format(bevPrice)} د.ع)"
                                    bevPrice < 0L -> " (${nf.format(bevPrice)} د.ع)"
                                    else -> " (مجاني)"
                                }
                                outLines.add("   🥤 المشروب: $bevName$priceNote")
                            }
                        }
                    }

                    if (outLines.isNotEmpty()) {
                        return outLines.joinToString("\n")
                    }
                }
            } catch (_: Throwable) {
            }
        }

        return linesWithoutTypeTag
    }

    private fun shouldHideFromOrderDialog(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return true
        }
        if (OrderTextParser.isMergedAddressOrNoteLine(trimmed)) return true

        val lower = trimmed.lowercase(Locale.ROOT)
        val hiddenPrefixes = listOf(
            "الحالة", "رابط الموقع", "الموقع", "موقع التوصيل",
            "الإحداثيات", "الاحداثيات",
            "الوقت والتاريخ", "الوقت", "التاريخ", "الأصناف", "الاصناف"
        )
        if (hiddenPrefixes.any { prefix ->
                lower.startsWith("$prefix:") || lower.startsWith("$prefix :") || lower == prefix
            }
        ) {
            return true
        }

        if (
            trimmed.contains("تم تسليم للمندوب") ||
            trimmed.contains("تم الاستلام وجاري التحضير") ||
            trimmed.contains("تم الرفض")
        ) {
            return true
        }

        return false
    }

    private fun createReceiptBox(
        context: Context,
        title: String,
        lines: List<String>,
        highlightLastLine: Boolean = false
    ): LinearLayout {
        val boxBg = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = 10f
            setStroke(3, Color.BLACK)
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = boxBg
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(24, 18, 24, 18)
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = 18
            }
            layoutParams = params

            addView(TextView(context).apply {
                text = title
                textSize = 16.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.BLACK)
                setPadding(0, 0, 0, 10)
            })

            addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    2
                ).apply {
                    bottomMargin = 10
                }
                setBackgroundColor(Color.BLACK)
            })

            lines.forEachIndexed { idx, rowText ->
                val isLast = highlightLastLine && idx == lines.lastIndex
                addView(TextView(context).apply {
                    text = rowText
                    textSize = if (isLast) 17.5f else 15.5f
                    setTypeface(
                        typeface,
                        if (isLast) Typeface.BOLD else Typeface.NORMAL
                    )
                    setTextColor(Color.BLACK)
                    setLineSpacing(6f, 1.15f)
                    if (idx < lines.lastIndex) {
                        setPadding(0, 0, 0, 6)
                    }
                })
            }
        }
    }

    private fun buildBillingRows(order: OrderItem): List<Pair<String, String>> {
        val isReservation = OrderStatusHelper.isReservation(order)
        val b = OrderBillingHelper.computeBilling(order)
        val rows = mutableListOf<Pair<String, String>>()
        if (isReservation) {
            rows.add("نوع الطلب" to "حجز")
        }
        rows.add("حساب الطلبات (الأصناف)" to OrderBillingHelper.formatIqd(b.itemsSubtotal))
        if (b.discountAmount > 0L) {
            val couponLabel = if (b.couponCode.isNotBlank()) "الخصم (${b.couponCode})" else "الخصم"
            rows.add(couponLabel to "-${OrderBillingHelper.formatIqd(b.discountAmount)}")
            rows.add("صافي الطلب بعد الخصم" to OrderBillingHelper.formatIqd(b.netItemsAmount))
        }
        if (!isReservation) {
            rows.add("أجرة التوصيل" to OrderBillingHelper.formatIqd(b.deliveryFee))
        }
        rows.add("المجموع النهائي" to OrderBillingHelper.formatIqd(b.finalTotal))
        return rows
    }

    private fun showOrderDialog(order: OrderItem) {
        if (isFinishing || isDestroyed) return
        try {
            val isReservation = OrderStatusHelper.isReservation(order)
            val formattedDetails = formatOrderDetailsForDisplay(order.details)
            val sections = splitDetailsIntoSections(formattedDetails)
            var orderTimeOnce = order.orderDateTime.trim()
            val cleanedItemLines = mutableListOf<String>()

            for (rawLine in formattedDetails.lines()) {
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                val lower = line.lowercase(Locale.ROOT)
                if (
                    orderTimeOnce.isBlank() &&
                    (lower.startsWith("الوقت والتاريخ:") || lower.startsWith("الوقت:") || lower.startsWith("التاريخ:"))
                ) {
                    orderTimeOnce = line.substringAfter(":", "").substringAfter("：", "").trim()
                    continue
                }
                if (shouldHideFromOrderDialog(line)) continue
                if (line !in sections.extraCustomerLines && sections.billingLines.none { line.startsWith(it.first) }) {
                    cleanedItemLines.add(line)
                }
            }

            val parsedAddrNotes = OrderTextParser.parse(
                rawNotes = order.customerNotes,
                rawDetails = order.details,
                explicitAddress = order.customerAddress
            )

            val detailedAddressLines = mutableListOf<String>().apply {
                if (!isReservation && parsedAddrNotes.address.isNotBlank()) {
                    add(parsedAddrNotes.address)
                }
            }

            val notesLines = mutableListOf<String>().apply {
                if (parsedAddrNotes.notes.isNotBlank()) {
                    add(parsedAddrNotes.notes)
                }
            }

            val customerLines = mutableListOf<String>().apply {
                add("الزبون: ${order.customerName}")
                if (isReservation) add("نوع الطلب: حجز")
                if (orderTimeOnce.isNotBlank()) add("وقت الطلب: $orderTimeOnce")
                if (order.phone.isNotBlank()) add("الهاتف: ${order.phone}")
                if (order.trackingCode.isNotBlank()) add("كود التتبع: ${order.trackingCode}")
            }

            val itemLines = mutableListOf<String>().apply {
                if (cleanedItemLines.isNotEmpty()) {
                    addAll(cleanedItemLines)
                } else {
                    add("لا توجد أصناف إضافية")
                }
            }

            val billingLines = buildBillingRows(order).map { (label, valStr) -> "$label: $valStr" }

            val acceptedDriver = !isReservation && isOrderAcceptedByDriver(order)
            val driverLines = mutableListOf<String>().apply {
                if (acceptedDriver) {
                    add("الحالة: تم تعيين سائق")
                    if (order.driverName.isNotBlank()) add("اسم السائق: ${order.driverName}")
                    if (order.driverPhone.isNotBlank()) add("هاتف السائق: ${order.driverPhone}")
                    if (order.vehicleType.isNotBlank()) add("المركبة: ${order.vehicleType}")
                    if (order.driverLat.isNotBlank() && order.driverLng.isNotBlank()) {
                        add("موقع السائق: ${order.driverLat}, ${order.driverLng}")
                    }
                }
            }

            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(20, 20, 20, 10)
                addView(createReceiptBox(this@MainActivity, "تفاصيل الزبون", customerLines))
                if (detailedAddressLines.isNotEmpty()) {
                    addView(createReceiptBox(this@MainActivity, "العنوان التفصيلي", detailedAddressLines))
                }
                if (notesLines.isNotEmpty()) {
                    addView(createReceiptBox(this@MainActivity, "ملاحظات إضافية", notesLines))
                }
                addView(createReceiptBox(this@MainActivity, "تفاصيل الطلب", itemLines))
                addView(
                    createReceiptBox(
                        this@MainActivity,
                        "الحسابات والتوصيل والخصم",
                        billingLines,
                        highlightLastLine = true
                    )
                )
                if (driverLines.isNotEmpty()) {
                    addView(createReceiptBox(this@MainActivity, "السائق والتتبع", driverLines))
                }
            }

            val scrollView = ScrollView(this).apply {
                addView(container)
            }

            val driverTrackUrl = resolveDriverTrackUrl(order)
            val locUrl = resolveLocationUrl(order)

            val builder = AlertDialog.Builder(this)
                .setTitle(if (isReservation) "طلب #${order.displayNumber} — حجز" else "طلب رقم #${order.displayNumber}")
                .setView(scrollView)

            when {
                isLocallyCompletedForRestaurant(order) -> {
                    builder.setPositiveButton("طباعة") { _, _ -> printThermalReceipt(order) }
                }
                OrderStatusHelper.isPreparing(order.status) -> {
                    builder.setPositiveButton("طباعة") { _, _ -> printThermalReceipt(order) }
                    builder.setNegativeButton("جاهز") { _, _ -> updateOrderStatus(order.id, "ready") }
                }
                OrderStatusHelper.isPickedUpOrDelivery(order.status) || OrderStatusHelper.isReady(order.status) -> {
                    val dialogCompleteLabel = when {
                        isReservation -> "تم تسليم طلب الحجز للزبون"
                        acceptedDriver -> "تأكيد استلام المندوب"
                        else -> "تم تسليم للمندوب خارجي"
                    }
                    builder.setPositiveButton(dialogCompleteLabel) { _, _ ->
                        handleCompleteButtonAction(order)
                    }
                    builder.setNegativeButton("طباعة") { _, _ -> printThermalReceipt(order) }
                }
                else -> {
                    builder.setPositiveButton("موافقة") { _, _ -> updateOrderStatus(order.id, "preparing") }
                    builder.setNegativeButton("رفض") { _, _ -> updateOrderStatus(order.id, "cancelled") }
                }
            }

            if (driverTrackUrl.isNotBlank()) {
                builder.setNeutralButton("تتبع السائق") { _, _ ->
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(driverTrackUrl)))
                }
            } else if (order.phone.isNotBlank()) {
                builder.setNeutralButton("واتساب") { _, _ -> openWhatsAppChat(order) }
            } else if (!isReservation && locUrl.isNotBlank()) {
                builder.setNeutralButton("فتح الموقع") { _, _ ->
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(locUrl)))
                }
            } else {
                builder.setNeutralButton("إغلاق", null)
            }

            builder.show()
        } catch (t: Throwable) {
            Toast.makeText(this, "تعذر فتح تفاصيل الطلب: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun escapeHtml(text: String): String {
        return text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }

    private data class SplitOrderSections(
        val itemsHtml: String,
        val billingLines: List<Pair<String, String>>,
        val extraCustomerLines: List<String>
    )

    private fun shouldRemoveFromReceipt(line: String): Boolean {
        val normalized = line.trim()
        if (normalized.isEmpty()) return true
        if (normalized.startsWith("http://") || normalized.startsWith("https://")) return true
        if (OrderTextParser.isMergedAddressOrNoteLine(normalized)) return true

        val lower = normalized.lowercase(Locale.ROOT)
        if (
            lower.startsWith("كود التتبع") || lower.startsWith("tracking_code") || lower.startsWith("tracking code") ||
            lower.startsWith("الموقع") || lower.startsWith("موقع التوصيل") || lower.startsWith("رابط الموقع") ||
            lower.startsWith("الإحداثيات") || lower.startsWith("الاحداثيات") || lower.startsWith("الوقت") ||
            lower.startsWith("التاريخ") || lower.startsWith("الوقت والتاريخ") || lower.startsWith("الأصناف") ||
            lower.startsWith("الاصناف")
        ) {
            return true
        }

        if (
            normalized.contains("تم الاستلام وجاري التحضير") ||
            normalized.contains("تم تسليم للمندوب") ||
            normalized.contains("تم الرفض") ||
            normalized.contains("مكتمل")
        ) {
            return true
        }

        return false
    }

    private fun splitDetailsIntoSections(rawDetails: String): SplitOrderSections {
        val formatted = formatOrderDetailsForDisplay(rawDetails)
        val itemsList = mutableListOf<String>()
        val billingLines = mutableListOf<Pair<String, String>>()
        val extraCustomerLines = mutableListOf<String>()

        val billingKeywords = listOf(
            "توصيل", "التوصيل", "كروة", "الكروة", "أجرة", "اجرة",
            "خصم", "الخصم", "كوبون", "الكوبون", "حساب الطلبات", "قيمة الطلب",
            "مجموع الأصناف", "مجموع الاصناف", "المجموع الفرعي", "المجموع النهائي", "الإجمالي", "صافي الطلب"
        )

        for (rawLine in formatted.lines()) {
            val line = rawLine.trim()
            if (shouldRemoveFromReceipt(line)) continue

            val matchedBilling = billingKeywords.any { kw ->
                line.startsWith(kw) || line.contains("$kw:") || line.contains("$kw :")
            }
            if (matchedBilling) {
                val parts = line.split(Regex("[:：]"), limit = 2)
                if (parts.size == 2 && parts[0].trim().isNotEmpty() && parts[1].trim().isNotEmpty()) {
                    billingLines.add(parts[0].trim() to parts[1].trim())
                } else {
                    billingLines.add(line to "")
                }
                continue
            }

            itemsList.add(line)
        }

        val itemsHtml = if (itemsList.isNotEmpty()) {
            itemsList.joinToString("") { itemLine ->
                "<div class=\"item-row\">${escapeHtml(itemLine)}</div>"
            }
        } else {
            "<div class=\"item-row\"></div>"
        }

        return SplitOrderSections(
            itemsHtml = itemsHtml,
            billingLines = billingLines,
            extraCustomerLines = extraCustomerLines
        )
    }

    private fun printThermalReceipt(order: OrderItem) {
        try {
            val isReservation = OrderStatusHelper.isReservation(order)
            val sections = splitDetailsIntoSections(order.details)
            val rows = buildBillingRows(order)
            val parsedAddrNotes = OrderTextParser.parse(
                rawNotes = order.customerNotes,
                rawDetails = order.details,
                explicitAddress = order.customerAddress
            )
            val orderTimeHtml = if (order.orderDateTime.isNotBlank()) {
                "<div class=\"order-time\">${escapeHtml(order.orderDateTime)}</div>"
            } else {
                ""
            }

            val customerRowsHtml = buildString {
                append("<div class=\"line\"><span class=\"bold\">الزبون:</span> ${escapeHtml(order.customerName)}</div>")
                if (isReservation) {
                    append("<div class=\"line\"><span class=\"bold\">نوع الطلب:</span> حجز</div>")
                }
                if (order.phone.isNotBlank()) {
                    append("<div class=\"line\"><span class=\"bold\">الهاتف:</span> ${escapeHtml(order.phone)}</div>")
                }
                if (order.trackingCode.isNotBlank()) {
                    append("<div class=\"line\"><span class=\"bold\">كود التتبع:</span> ${escapeHtml(order.trackingCode)}</div>")
                }
            }

            val addressSectionHtml = if (!isReservation && parsedAddrNotes.address.isNotBlank()) {
                """
                    <div class="section-box">
                        <div class="section-title">العنوان التفصيلي</div>
                        <div class="line">${escapeHtml(parsedAddrNotes.address)}</div>
                    </div>
                """.trimIndent()
            } else {
                ""
            }

            val notesSectionHtml = if (parsedAddrNotes.notes.isNotBlank()) {
                """
                    <div class="section-box">
                        <div class="section-title">ملاحظات إضافية</div>
                        <div class="line">${escapeHtml(parsedAddrNotes.notes)}</div>
                    </div>
                """.trimIndent()
            } else {
                ""
            }

            val itemsSectionHtml = buildString {
                if (isReservation) {
                    append("<div class=\"item-row\">نوع الطلب: حجز</div>")
                }
                append(sections.itemsHtml)
            }

            val billingRowsHtml = buildString {
                for ((idx, pair) in rows.withIndex()) {
                    val (label, value) = pair
                    val isFinal = idx == rows.lastIndex
                    if (isFinal) {
                        append("<div class=\"grand-total\"><span>${escapeHtml(label)}:</span><span>${escapeHtml(value)}</span></div>")
                    } else {
                        append("<div class=\"calc-row\"><span>${escapeHtml(label)}</span><span class=\"bold\">${escapeHtml(value)}</span></div>")
                    }
                }
            }

            val htmlReceipt = """
                <!DOCTYPE html>
                <html dir="rtl" lang="ar">
                <head>
                    <meta charset="UTF-8">
                    <style>
                        * { box-sizing: border-box; word-wrap: break-word; overflow-wrap: break-word; }
                        @page { margin: 0; }
                        html, body {
                            width: 100%; max-width: 100%; margin: 0; padding: 2px 2px 10mm 2px;
                            font-family: Tahoma, Arial, sans-serif; font-size: 13.5px; font-weight: 700;
                            line-height: 1.5; color: #000;
                        }
                        .header { width: 100%; text-align: center; padding-bottom: 6px; margin-bottom: 8px; border-bottom: 2px solid #000; }
                        .brand { font-size: 16.5px; font-weight: 900; }
                        .order-time { font-size: 12.5px; font-weight: 800; margin-top: 3px; }
                        .order-num { font-size: 14.5px; font-weight: 900; margin-top: 2px; }
                        .section-box { width: 100%; border: 1.5px solid #000; border-radius: 5px; padding: 6px; margin-bottom: 8px; }
                        .section-title { font-size: 14px; font-weight: 900; padding-bottom: 4px; margin-bottom: 5px; border-bottom: 1.5px dashed #000; }
                        .line { margin-bottom: 3px; font-size: 13px; }
                        .line:last-child { margin-bottom: 0; }
                        .bold { font-weight: 900; }
                        .item-row { padding: 4px 0; border-bottom: 1px dashed #444; font-size: 13.5px; font-weight: 800; }
                        .item-row:last-child { border-bottom: none; padding-bottom: 0; }
                        .calc-row { display: flex; justify-content: space-between; gap: 6px; padding: 3px 0; font-size: 13px; }
                        .grand-total { display: flex; justify-content: space-between; gap: 6px; font-size: 15px; font-weight: 900; margin-top: 5px; padding-top: 5px; border-top: 2px solid #000; }
                        .footer { width: 100%; text-align: center; font-size: 13px; font-weight: 800; margin-top: 6px; }
                    </style>
                </head>
                <body>
                    <div class="header">
                        <div class="brand">فريش فرايز - Fresh Fries</div>
                        $orderTimeHtml
                        <div class="order-num">طلب رقم #${escapeHtml(order.displayNumber)}${if (isReservation) " — حجز" else ""}</div>
                    </div>
                    <div class="section-box">
                        <div class="section-title">تفاصيل الزبون</div>
                        $customerRowsHtml
                    </div>
                    $addressSectionHtml
                    $notesSectionHtml
                    <div class="section-box">
                        <div class="section-title">تفاصيل الطلب</div>
                        $itemsSectionHtml
                    </div>
                    <div class="section-box">
                        <div class="section-title">الحسابات والتوصيل والخصم</div>
                        $billingRowsHtml
                    </div>
                    <div class="footer">شكراً لاختياركم فريش فرايز</div>
                </body>
                </html>
            """.trimIndent()

            val printWebView = WebView(this)
            printWebView.settings.defaultTextEncodingName = "UTF-8"
            printWebView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (isFinishing || isDestroyed) return
                    try {
                        val printManager = getSystemService(PRINT_SERVICE) as? PrintManager ?: return
                        val jobName = "FreshFries_Order_${order.displayNumber}"
                        val printAdapter = view?.createPrintDocumentAdapter(jobName) ?: return
                        val attributes = PrintAttributes.Builder()
                            .setMediaSize(PrintAttributes.MediaSize.ISO_A7)
                            .setResolution(PrintAttributes.Resolution("POS_58MM", "Thermal POS 58mm", 203, 203))
                            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                            .build()
                        printManager.print(jobName, printAdapter, attributes)
                    } catch (t: Throwable) {
                        Toast.makeText(this@MainActivity, "خطأ أثناء الطباعة: ${t.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            printWebView.loadDataWithBaseURL(null, htmlReceipt, "text/html", "UTF-8", null)
        } catch (t: Throwable) {
            Toast.makeText(this, "تعذر فتح الطباعة: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun fetchPendingOrders() {
        if (isFetching) return
        isFetching = true

        Thread {
            var conn: HttpURLConnection? = null
            try {
                val cleanBase = baseUrl.trimEnd('/')
                val cleanPath = if (ordersEndpoint.startsWith("/")) ordersEndpoint else "/$ordersEndpoint"
                val urlString = "$cleanBase$cleanPath?api_key=$apiKey&include_all=1"

                val url = URL(urlString)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15000
                    readTimeout = 20000
                    setRequestProperty("Accept", "application/json")
                }

                val responseCode = conn.responseCode
                val stream = if (responseCode in 200..299) conn.inputStream else conn.errorStream
                val rawBody = stream?.let { s ->
                    BufferedReader(InputStreamReader(s, "UTF-8")).use { it.readText() }
                } ?: ""

                if (responseCode !in 200..299) {
                    consecutiveFetchErrors++
                    mainHandler.post {
                        if (!isFinishing && !isDestroyed) {
                            tvStatus?.text = if (consecutiveFetchErrors >= 3) {
                                "خطأ HTTP $responseCode من السيرفر"
                            } else {
                                "إعادة تحديث الطلبات..."
                            }
                        }
                    }
                    return@Thread
                }

                val trimmed = rawBody.trim()
                if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) {
                    consecutiveFetchErrors++
                    mainHandler.post {
                        if (!isFinishing && !isDestroyed) {
                            tvStatus?.text = if (consecutiveFetchErrors >= 3) {
                                "استجابة غير متوقعة من السيرفر"
                            } else {
                                "إعادة تحديث الطلبات..."
                            }
                        }
                    }
                    return@Thread
                }

                consecutiveFetchErrors = 0
                val parsedOrders = parseOrdersJson(trimmed)
                val alertableOrders = parsedOrders.filter {
                    OrderStatusHelper.shouldAlertForOrder(it, locallyCompletedIds)
                }
                val currentAlertableIds = alertableOrders.map { it.id }.toSet()
                val brandNewOrders = alertableOrders.filter { it.id !in notifiedOrderIds }

                notifiedOrderIds.retainAll(currentAlertableIds)
                if (brandNewOrders.isNotEmpty()) {
                    notifiedOrderIds.addAll(brandNewOrders.map { it.id })
                }
                saveNotifiedOrderIds()
                knownPendingIds = currentAlertableIds

                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post

                    val nowMs = System.currentTimeMillis()
                    recentDriverOverrides.entries.removeIf { it.value.expiresAtMs <= nowMs }

                    val existingById = allOrders.associateBy { it.id }
                    val mergedOrders = parsedOrders.map { srv ->
                        val prev = existingById[srv.id]
                        val srvCompleted = OrderStatusHelper.isCompleted(srv.status) || srv.completedAt.isNotBlank()
                        val srvCancelled = OrderStatusHelper.isCancelled(srv.status)

                        if (srvCompleted || srvCancelled) {
                            locallyCompletedIds.remove(srv.id)
                            recentDriverOverrides.remove(srv.id)
                            recentStatusOverrides.remove(srv.id)
                        }

                        val isReservation = OrderStatusHelper.isReservation(srv)
                        if (isReservation) {
                            stopDriverSearchForOrder(srv.id)
                        }

                        val srvStatusNorm = if (srvCompleted) "delivered" else OrderStatusHelper.normalize(srv.status)
                        val srvDispatch = OrderStatusHelper.normalize(srv.dispatchStatus)
                        val prevStatusNorm = prev?.let { OrderStatusHelper.normalize(it.status) }.orEmpty()
                        val prevDispatchNorm = prev?.let { OrderStatusHelper.normalize(it.dispatchStatus) }.orEmpty()

                        val isPickedUpNow = !isReservation && !srvCompleted && (
                            OrderStatusHelper.isPickedUpOrDelivery(srvStatusNorm) ||
                                srvDispatch in setOf("picked_up", "on_the_way", "handed_to_driver", "out_for_delivery")
                            )

                        val wasPickedUpBefore = !isReservation && !srvCompleted && (
                            OrderStatusHelper.isPickedUpOrDelivery(prevStatusNorm) ||
                                prevDispatchNorm in setOf("picked_up", "on_the_way", "handed_to_driver", "out_for_delivery")
                            )

                        val isReadyNow = !srvCompleted && !srvCancelled && !isPickedUpNow && (
                            OrderStatusHelper.isReady(srvStatusNorm) ||
                                (!isReservation && OrderStatusHelper.isReady(srvDispatch))
                            )

                        val lockedAsCompletedLocally = srv.id in locallyCompletedIds && !srvCancelled

                        val effectiveStatus = when {
                            srvCompleted -> "delivered"
                            srvCancelled -> "cancelled"
                            isPickedUpNow -> "picked_up"
                            wasPickedUpBefore && !OrderStatusHelper.isTerminal(srvStatusNorm) -> "picked_up"
                            isReadyNow -> "ready"
                            else -> {
                                val overrideEntry = recentStatusOverrides[srv.id]
                                if (overrideEntry != null && overrideEntry.second > nowMs) {
                                    val ovNorm = OrderStatusHelper.normalize(overrideEntry.first)
                                    val serverProgressedPastOverride =
                                        (ovNorm == "preparing" && (isReadyNow || isPickedUpNow || srvCompleted)) ||
                                            (ovNorm == "ready" && (isPickedUpNow || srvCompleted)) ||
                                            (OrderStatusHelper.isPickedUpOrDelivery(ovNorm) && srvCompleted)
                                    if (srvStatusNorm == ovNorm || serverProgressedPastOverride) {
                                        recentStatusOverrides.remove(srv.id)
                                        srv.status
                                    } else {
                                        if (ovNorm == "preparing" && isReadyNow) {
                                            recentStatusOverrides.remove(srv.id)
                                            "ready"
                                        } else {
                                            overrideEntry.first
                                        }
                                    }
                                } else {
                                    recentStatusOverrides.remove(srv.id)
                                    srv.status
                                }
                            }
                        }

                        val effectiveCompleted = OrderStatusHelper.isCompleted(effectiveStatus)
                        val driverOverride = if (!isReservation && !srvCancelled) recentDriverOverrides[srv.id] else null

                        val serverHasDriverInfo = srv.driverName.isNotBlank() ||
                            srv.driverPhone.isNotBlank() ||
                            srv.driverId > 0 ||
                            srv.driverAssigned
                        if (serverHasDriverInfo && driverOverride != null) {
                            recentDriverOverrides.remove(srv.id)
                        }

                        val effectiveDispatch = when {
                            effectiveCompleted || srvDispatch == "delivered" -> "delivered"
                            OrderStatusHelper.isPickedUpOrDelivery(effectiveStatus) || isPickedUpNow -> "picked_up"
                            OrderStatusHelper.isReady(effectiveStatus) || isReadyNow -> "ready"
                            isReservation -> ""
                            srvDispatch in setOf("accepted", "on_the_way", "handed_to_driver", "out_for_delivery") -> srvDispatch
                            driverOverride != null -> driverOverride.dispatchStatus
                            else -> srv.dispatchStatus
                        }

                        val activeRadius = activeSearchRadiusByOrder[srv.id]

                        val acceptedByServer = !isReservation && (
                            serverHasDriverInfo ||
                                effectiveDispatch in setOf("accepted", "ready", "picked_up", "delivered", "on_the_way", "handed_to_driver", "out_for_delivery")
                            )

                        val acceptedPreviously = !isReservation && prev != null &&
                            isOrderAcceptedByDriver(prev) &&
                            !OrderStatusHelper.isCancelled(effectiveStatus)

                        val finalAccepted = acceptedByServer || driverOverride != null || acceptedPreviously

                        val isSearchingNow = !isReservation &&
                            !effectiveCompleted &&
                            !finalAccepted &&
                            !OrderStatusHelper.isTerminal(effectiveStatus) &&
                            !OrderStatusHelper.isPickedUpOrDelivery(effectiveStatus) &&
                            (activeSearchRunnables.containsKey(srv.id) || effectiveDispatch in setOf("searching", "offered"))

                        val resolvedDriverId = if (finalAccepted) {
                            when {
                                srv.driverId > 0 -> srv.driverId
                                driverOverride != null && driverOverride.driverId > 0 -> driverOverride.driverId
                                else -> prev?.driverId ?: 0
                            }
                        } else 0

                        val resolvedDriverName = if (finalAccepted) {
                            srv.driverName.ifBlank { driverOverride?.driverName.orEmpty() }.ifBlank { prev?.driverName.orEmpty() }
                        } else ""

                        val resolvedDriverPhone = if (finalAccepted) {
                            srv.driverPhone.ifBlank { driverOverride?.driverPhone.orEmpty() }.ifBlank { prev?.driverPhone.orEmpty() }
                        } else ""

                        val resolvedVehicle = if (finalAccepted) {
                            srv.vehicleType.ifBlank { driverOverride?.vehicleType.orEmpty() }.ifBlank { prev?.vehicleType.orEmpty() }
                        } else ""

                        val resolvedDriverLat = if (finalAccepted) {
                            srv.driverLat.ifBlank { driverOverride?.driverLat.orEmpty() }.ifBlank { prev?.driverLat.orEmpty() }
                        } else ""

                        val resolvedDriverLng = if (finalAccepted) {
                            srv.driverLng.ifBlank { driverOverride?.driverLng.orEmpty() }.ifBlank { prev?.driverLng.orEmpty() }
                        } else ""

                        if (isReservation || effectiveCompleted || finalAccepted || OrderStatusHelper.isTerminal(effectiveStatus) || OrderStatusHelper.isPickedUpOrDelivery(effectiveStatus)) {
                            stopDriverSearchForOrder(srv.id)
                        }

                        val resolvedCompletedAt = when {
                            effectiveCompleted -> srv.completedAt.ifBlank { prev?.completedAt.orEmpty() }.ifBlank { currentBaghdadTimestamp() }
                            lockedAsCompletedLocally -> prev?.completedAt.orEmpty().ifBlank { currentBaghdadTimestamp() }
                            else -> srv.completedAt
                        }

                        val resolvedNotes = srv.customerNotes.ifBlank { prev?.customerNotes.orEmpty() }
                        val resolvedAddress = srv.customerAddress.ifBlank { prev?.customerAddress.orEmpty() }

                        srv.copy(
                            status = effectiveStatus,
                            completedAt = resolvedCompletedAt,
                            driverAssigned = finalAccepted,
                            driverId = resolvedDriverId,
                            driverName = resolvedDriverName,
                            driverPhone = resolvedDriverPhone,
                            vehicleType = resolvedVehicle,
                            driverLat = resolvedDriverLat,
                            driverLng = resolvedDriverLng,
                            customerNotes = resolvedNotes,
                            customerAddress = resolvedAddress,
                            dispatchStatus = when {
                                effectiveCompleted || effectiveDispatch == "delivered" -> "delivered"
                                OrderStatusHelper.isPickedUpOrDelivery(effectiveStatus) || effectiveDispatch == "picked_up" -> "picked_up"
                                OrderStatusHelper.isReady(effectiveStatus) || effectiveDispatch == "ready" -> "ready"
                                isReservation -> ""
                                finalAccepted -> if (effectiveDispatch.isNotBlank()) effectiveDispatch else "accepted"
                                isSearchingNow -> "searching"
                                else -> effectiveDispatch
                            },
                            searchRadiusKm = activeRadius ?: srv.searchRadiusKm.coerceAtLeast(1)
                        )
                    }

                    allOrders.clear()
                    allOrders.addAll(mergedOrders)
                    updateTabUiState()
                    refreshDisplayedOrders()

                    if (brandNewOrders.isNotEmpty()) {
                        startContinuousAlarm(brandNewOrders.first())
                    } else if (currentAlertableIds.isEmpty() && isAlarmPlaying) {
                        stopContinuousAlarm()
                    }

                    val activeCount = allOrders.count { !isLocallyCompletedForRestaurant(it) && !OrderStatusHelper.isCancelled(it.status) }
                    val completedCount = allOrders.count { isLocallyCompletedForRestaurant(it) }
                    tvStatus?.text = "متصل | نشطة: $activeCount | مكتملة: $completedCount (${currentBaghdadTimestamp()})"
                }
            } catch (t: Throwable) {
                consecutiveFetchErrors++
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        val reason = t.message.orEmpty()
                        tvStatus?.text = if (consecutiveFetchErrors >= 3) {
                            "تعذر الاتصال بالسيرفر: $reason"
                        } else {
                            "جاري إعادة الاتصال بالسيرفر..."
                        }
                    }
                }
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {
                }
                isFetching = false
            }
        }.start()
    }

    private fun parseOrdersJson(jsonStr: String): List<OrderItem> {
        val result = mutableListOf<OrderItem>()

        val array: JSONArray = if (jsonStr.startsWith("[")) {
            JSONArray(jsonStr)
        } else {
            val root = JSONObject(jsonStr)
            when {
                root.has("orders") && root.get("orders") is JSONArray -> root.getJSONArray("orders")
                root.has("data") && root.get("data") is JSONArray -> root.getJSONArray("data")
                else -> JSONArray()
            }
        }

        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue

            val id = obj.optString("id", obj.optString("order_id", i.toString())).trim()
            val displayNumber = obj.optString(
                "order_code",
                obj.optString(
                    "order_number",
                    obj.optString("display_number", obj.optString("code", id))
                )
            ).trim().ifEmpty { id }

            val customerName = obj.optString(
                "customer_name",
                obj.optString("name", obj.optString("client_name", "زبون"))
            ).trim().ifEmpty { "زبون" }

            val phone = obj.optString(
                "phone",
                obj.optString("customer_phone", obj.optString("mobile", ""))
            ).trim()

            val total = obj.optString(
                "total",
                obj.optString("total_price", obj.optString("amount", "0"))
            ).trim()

            val rawDetails = when {
                obj.has("details") && !obj.isNull("details") -> obj.optString("details", "")
                obj.has("items_summary") && !obj.isNull("items_summary") -> obj.optString("items_summary", "")
                obj.has("items") && !obj.isNull("items") -> obj.opt("items").toString()
                obj.has("order_details") && !obj.isNull("order_details") -> obj.optString("order_details", "")
                else -> ""
            }.trim()

            val notesStr = obj.optString(
                "notes",
                obj.optString(
                    "order_notes",
                    obj.optString(
                        "customer_notes",
                        obj.optString("note", obj.optString("order_note", ""))
                    )
                )
            ).trim()

            val addressStr = listOf(
                "address", "customer_address", "delivery_address", "detailed_address",
                "shipping_address", "full_address", "address_line", "street", "area",
                "landmark", "nearest_landmark"
            ).firstNotNullOfOrNull { key ->
                obj.optString(key, "").trim().takeIf { it.isNotEmpty() }
            }.orEmpty()

            val isReservationFlag = obj.optBoolean("is_reservation", false)
            val isCompletedFlag = obj.optBoolean("is_completed", false)
            val rawOrderType = obj.optString(
                "order_type",
                obj.optString("delivery_type", obj.optString("service_type", obj.optString("type", "")))
            ).trim()

            val resolvedOrderType = when {
                isReservationFlag -> "reservation"
                rawOrderType.isNotBlank() -> rawOrderType
                notesStr.contains("حجز", ignoreCase = true) || notesStr.contains("reservation", ignoreCase = true) -> "reservation"
                else -> ""
            }

            val finalDetails = if (
                (resolvedOrderType.equals("reservation", ignoreCase = true) ||
                    notesStr.contains("حجز", ignoreCase = true)) &&
                !rawDetails.contains("حجز", ignoreCase = true)
            ) {
                if (rawDetails.isBlank()) "نوع الطلب: حجز" else "نوع الطلب: حجز\n$rawDetails"
            } else {
                rawDetails
            }

            val rawStatus = obj.optString("status", obj.optString("order_status", "pending")).trim()
            val status = if (isCompletedFlag && !OrderStatusHelper.isCompleted(rawStatus)) "delivered" else rawStatus
            val orderDateTime = obj.optString(
                "created_at",
                obj.optString("order_time", obj.optString("date_time", obj.optString("time", "")))
            ).trim()
            val acceptedAt = obj.optString("accepted_at", obj.optString("preparing_at", "")).trim()
            val completedAt = obj.optString("completed_at", obj.optString("delivered_at", "")).trim()

            val isResItem = resolvedOrderType.equals("reservation", ignoreCase = true) ||
                resolvedOrderType.contains("حجز", ignoreCase = true) ||
                finalDetails.contains("حجز", ignoreCase = true)

            val latitude = if (isResItem) "" else obj.optString("latitude", obj.optString("lat", "")).trim()
            val longitude = if (isResItem) "" else obj.optString("longitude", obj.optString("lng", obj.optString("lon", ""))).trim()
            val locationUrl = if (isResItem) "" else obj.optString(
                "location_url",
                obj.optString("map_url", obj.optString("google_maps_url", obj.optString("maps_url", "")))
            ).trim()

            val dispatchStatus = if (isResItem) "" else obj.optString("dispatch_status", "").trim()
            val driverAssigned = if (isResItem) false else when (val rawAssign = obj.opt("driver_assigned")) {
                is Boolean -> rawAssign
                is Number -> rawAssign.toInt() != 0
                is String -> rawAssign.trim().lowercase(Locale.ROOT) in setOf("1", "true", "yes")
                else -> false
            }
            val driverId = if (isResItem) 0 else obj.optInt("driver_id", 0)
            val driverName = if (isResItem) "" else obj.optString("driver_name", "").trim()
            val driverPhone = if (isResItem) "" else obj.optString("driver_phone", "").trim()
            val vehicleType = if (isResItem) "" else obj.optString("vehicle_type", "").trim()
            val driverLat = if (isResItem) "" else obj.optString("driver_lat", "").trim()
            val driverLng = if (isResItem) "" else obj.optString("driver_lng", "").trim()
            val isInsulated = obj.optInt("is_insulated", 1)
            val searchRadiusKm = obj.optInt("search_radius_km", 1).coerceIn(1, 15)

            val itemsSubtotal = if (obj.has("items_subtotal") && !obj.isNull("items_subtotal")) {
                OrderBillingHelper.parseAmount(obj.optString("items_subtotal"))
            } else null

            val couponDiscount = if (obj.has("coupon_discount") && !obj.isNull("coupon_discount")) {
                OrderBillingHelper.parseAmount(obj.optString("coupon_discount"))
            } else null

            val couponCode = obj.optString("coupon_code", "").trim()

            val deliveryFee = if (isResItem) {
                0L
            } else if (obj.has("delivery_fee") && !obj.isNull("delivery_fee")) {
                OrderBillingHelper.parseAmount(obj.optString("delivery_fee"))
            } else null

            val finalTotalAmount = if (obj.has("final_total") && !obj.isNull("final_total")) {
                OrderBillingHelper.parseAmount(obj.optString("final_total"))
            } else null

            val trackingCode = obj.optString("tracking_code", "").trim()

            result.add(
                OrderItem(
                    id = id,
                    displayNumber = displayNumber,
                    customerName = customerName,
                    phone = phone,
                    total = total,
                    details = finalDetails,
                    status = status,
                    orderDateTime = orderDateTime,
                    acceptedAt = acceptedAt,
                    completedAt = completedAt,
                    latitude = latitude,
                    longitude = longitude,
                    locationUrl = locationUrl,
                    dispatchStatus = dispatchStatus,
                    driverAssigned = driverAssigned,
                    driverId = driverId,
                    driverName = driverName,
                    driverPhone = driverPhone,
                    vehicleType = vehicleType,
                    driverLat = driverLat,
                    driverLng = driverLng,
                    isInsulated = isInsulated,
                    itemsSubtotal = itemsSubtotal,
                    couponDiscount = couponDiscount,
                    couponCode = couponCode,
                    deliveryFee = deliveryFee,
                    finalTotalAmount = finalTotalAmount,
                    trackingCode = trackingCode,
                    searchRadiusKm = searchRadiusKm,
                    orderType = resolvedOrderType,
                    customerNotes = notesStr,
                    customerAddress = addressStr
                )
            )
        }

        return result
    }

    private fun updateOrderStatus(
        orderId: String,
        newStatus: String,
        isExternalCourier: Boolean = false,
        completeInAppOnly: Boolean = false
    ) {
        if (orderId.isBlank()) return

        val flightKey = "$orderId:$newStatus"
        if (!inFlightStatusUpdates.add(flightKey)) return

        notifiedOrderIds.add(orderId)
        saveNotifiedOrderIds()

        val targetOrderSnapshot = allOrders.find { it.id == orderId }
        val isReservationOrder = targetOrderSnapshot != null && OrderStatusHelper.isReservation(targetOrderSnapshot)
        val isFinalDeliveryCompletion = newStatus == "completed" || newStatus == "delivered"
        val isFinishingInRestaurantApp = isFinalDeliveryCompletion || completeInAppOnly

        if (newStatus == "preparing" || newStatus == "ready" || newStatus == "cancelled" || isFinishingInRestaurantApp) {
            stopContinuousAlarm()
        }
        if (OrderStatusHelper.isTerminal(newStatus) || isFinishingInRestaurantApp) {
            stopDriverSearchForOrder(orderId)
        }

        val nowStr = currentBaghdadTimestamp()
        val nowMs = System.currentTimeMillis()
        recentStatusOverrides[orderId] = newStatus to (nowMs + 60_000L)

        if (isFinishingInRestaurantApp) {
            locallyCompletedIds.add(orderId)
            knownPendingIds = knownPendingIds - orderId
        }

        val immediateIdx = allOrders.indexOfFirst { it.id == orderId }
        if (immediateIdx != -1) {
            val current = allOrders[immediateIdx]
            val keepAdvancedStatus = OrderStatusHelper.isPickedUpOrDelivery(current.status) || OrderStatusHelper.isCompleted(current.status)
            val effectiveNewStatus = if (newStatus == "ready" && keepAdvancedStatus) current.status else newStatus

            allOrders[immediateIdx] = current.copy(
                status = effectiveNewStatus,
                dispatchStatus = when {
                    completeInAppOnly && OrderStatusHelper.isPickedUpOrDelivery(effectiveNewStatus) -> "picked_up"
                    effectiveNewStatus == "ready" -> "ready"
                    isReservationOrder -> ""
                    else -> current.dispatchStatus
                },
                acceptedAt = if (newStatus == "preparing" && current.acceptedAt.isBlank()) nowStr else current.acceptedAt,
                completedAt = if (isFinishingInRestaurantApp && current.completedAt.isBlank()) nowStr else current.completedAt
            )
            updateTabUiState()
            refreshDisplayedOrders()
        }

        Thread {
            var conn: HttpURLConnection? = null
            try {
                val cleanBase = baseUrl.trimEnd('/')
                val cleanPath = if (updateOrderEndpoint.startsWith("/")) updateOrderEndpoint else "/$updateOrderEndpoint"
                val urlString = "$cleanBase$cleanPath"

                val url = URL(urlString)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 20000
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                }

                val postData = buildString {
                    append("api_key=").append(URLEncoder.encode(apiKey, "UTF-8"))
                    append("&order_id=").append(URLEncoder.encode(orderId, "UTF-8"))
                    if (targetOrderSnapshot?.trackingCode?.isNotBlank() == true) {
                        append("&tracking_code=").append(URLEncoder.encode(targetOrderSnapshot.trackingCode, "UTF-8"))
                    }
                    if (targetOrderSnapshot?.displayNumber?.isNotBlank() == true) {
                        append("&order_code=").append(URLEncoder.encode(targetOrderSnapshot.displayNumber, "UTF-8"))
                    }
                    if (isReservationOrder) {
                        append("&order_type=").append(URLEncoder.encode("reservation", "UTF-8"))
                        append("&is_reservation=1")
                    }
                    append("&status=").append(URLEncoder.encode(newStatus, "UTF-8"))
                    if (newStatus == "ready") {
                        if (!isReservationOrder) {
                            append("&dispatch_status=").append(URLEncoder.encode("ready", "UTF-8"))
                        } else {
                            append("&status_note=").append(URLEncoder.encode("الحجز جاهز بانتظار استلامك", "UTF-8"))
                        }
                    }
                    if (completeInAppOnly) {
                        append("&driver_picked_up=1")
                        append("&customer_completed=0")
                    }
                    if (isFinalDeliveryCompletion && isExternalCourier) {
                        append("&external_courier=1")
                    }
                    if (newStatus == "preparing") {
                        append("&accepted_at=").append(URLEncoder.encode(nowStr, "UTF-8"))
                    } else if (isFinalDeliveryCompletion) {
                        append("&completed_at=").append(URLEncoder.encode(nowStr, "UTF-8"))
                    }
                }

                OutputStreamWriter(conn.outputStream, "UTF-8").use { writer ->
                    writer.write(postData)
                    writer.flush()
                }

                val responseCode = conn.responseCode
                val stream = if (responseCode in 200..299) conn.inputStream else conn.errorStream
                val rawBody = stream?.let { s ->
                    BufferedReader(InputStreamReader(s, "UTF-8")).use { it.readText() }
                } ?: ""

                val jsonObj: JSONObject? = try {
                    JSONObject(rawBody.trim())
                } catch (_: Throwable) {
                    null
                }

                val isSuccess = responseCode in 200..299 && (
                    (jsonObj?.optBoolean("ok", false) == true) ||
                        (jsonObj?.optBoolean("success", false) == true) ||
                        rawBody.contains("\"ok\":true", ignoreCase = true) ||
                        rawBody.contains("\"success\":true", ignoreCase = true)
                    )

                mainHandler.post {
                    inFlightStatusUpdates.remove(flightKey)
                    if (isFinishing || isDestroyed) return@post

                    if (isSuccess) {
                        val targetOrder = allOrders.find { it.id == orderId }
                        val isRes = targetOrder != null && OrderStatusHelper.isReservation(targetOrder)
                        val label = when {
                            completeInAppOnly -> "تم تأكيد استلام المندوب - الطلب بطريقه للزبون"
                            newStatus == "preparing" -> if (isRes) "تم تأكيد الحجز وجاري التحضير" else "تم قبول طلبك وجاري التحضير"
                            newStatus == "ready" -> if (isRes) "الحجز جاهز بانتظار استلامك" else "جاهز - بانتظار استلام المندوب"
                            newStatus == "completed" || newStatus == "delivered" -> "تم التسليم للزبون - مكتمل"
                            newStatus == "cancelled" -> "تم الرفض"
                            else -> "تم تحديث حالة الطلب"
                        }
                        Toast.makeText(this@MainActivity, label, Toast.LENGTH_SHORT).show()

                        mainHandler.postDelayed({
                            if (!isFinishing && !isDestroyed) fetchPendingOrders()
                        }, 1000L)
                    } else {
                        recentStatusOverrides.remove(orderId)
                        if (isFinishingInRestaurantApp) {
                            locallyCompletedIds.remove(orderId)
                        }
                        val serverError = jsonObj?.optString("error", "")
                            ?.ifBlank { jsonObj.optString("message", "") }
                            ?.ifBlank { rawBody.take(120) }
                            ?: "فشل تحديث الطلب"
                        Toast.makeText(this@MainActivity, "تعذر التحديث: $serverError", Toast.LENGTH_LONG).show()
                        fetchPendingOrders()
                    }
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    inFlightStatusUpdates.remove(flightKey)
                    if (!isFinishing && !isDestroyed) {
                        recentStatusOverrides.remove(orderId)
                        if (isFinishingInRestaurantApp) {
                            locallyCompletedIds.remove(orderId)
                        }
                        Toast.makeText(this@MainActivity, "خطأ في الاتصال: ${t.message}", Toast.LENGTH_LONG).show()
                        fetchPendingOrders()
                    }
                }
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {
                }
            }
        }.start()
    }
}
