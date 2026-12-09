package com.freshfriesiq.orders

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class OrderFilterTab {
    ACTIVE,
    COMPLETED
}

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
    val completedAt: String = ""
)

class MainActivity : AppCompatActivity() {

    private val baseUrl = "https://freshfriesiq.com"
    private val ordersEndpoint = "/home/api_get_pending_orders.php"
    private val updateOrderEndpoint = "/home/api_update_order.php"
    private val apiKey = "speedlink147"
    private val pollIntervalMs = 5000L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val allOrders = mutableListOf<OrderItem>()
    private val displayedOrders = mutableListOf<OrderItem>()
    private var adapter: OrdersAdapter? = null
    private var currentTab = OrderFilterTab.ACTIVE

    private var tvStatus: TextView? = null
    private var btnStopAlarm: Button? = null
    private var btnTabActive: Button? = null
    private var btnTabCompleted: Button? = null
    private var rvOrders: RecyclerView? = null

    private var mediaPlayer: MediaPlayer? = null
    private var isAlarmPlaying = false
    private var knownPendingIds = setOf<String>()

    @Volatile
    private var isFetching = false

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
                onCancelClick = { order -> updateOrderStatus(order.id, "cancelled") },
                onPrintClick = { order -> printThermalReceipt(order) }
            )
            adapter = ordersAdapter

            rvOrders?.layoutManager = LinearLayoutManager(this)
            rvOrders?.adapter = ordersAdapter

            btnStopAlarm?.visibility = View.GONE
            btnStopAlarm?.setOnClickListener {
                stopContinuousAlarm()
            }

            updateTabUiState()
            tvStatus?.text = "جاري الاتصال بالسيرفر..."
        } catch (t: Throwable) {
            Toast.makeText(this, "خطأ في تشغيل التطبيق: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        try {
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
        stopContinuousAlarm()
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun switchTab(tab: OrderFilterTab) {
        currentTab = tab
        updateTabUiState()
        refreshDisplayedOrders()
    }

    private fun isCompletedOrder(status: String): Boolean {
        val s = status.lowercase().trim()
        return s == "completed" || s == "done" || s == "delivered" || s == "ready" || s == "handed_to_driver"
    }

    private fun updateTabUiState() {
        val activeCount = allOrders.count { !isCompletedOrder(it.status) }
        val completedCount = allOrders.count { isCompletedOrder(it.status) }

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
            OrderFilterTab.ACTIVE -> allOrders.filter { !isCompletedOrder(it.status) }
            OrderFilterTab.COMPLETED -> allOrders.filter { isCompletedOrder(it.status) }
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

    private fun openWhatsAppChat(order: OrderItem) {
        try {
            val waPhone = normalizeIraqPhone(order.phone)
            if (waPhone.isBlank()) {
                Toast.makeText(this, "رقم هاتف الزبون غير متوفر", Toast.LENGTH_SHORT).show()
                return
            }

            val message = buildString {
                append("مرحباً ${order.customerName}،\n")
                append("بخصوص طلبك رقم #${order.displayNumber} من فريش فرايز.\n")
                if (order.orderDateTime.isNotBlank()) append("الوقت والتاريخ: ${order.orderDateTime}\n")
                if (order.total.isNotBlank()) append("الإجمالي: ${order.total}\n")
                append("نحن بخدمتك.")
            }.trim()

            val encodedMsg = URLEncoder.encode(message, "UTF-8")
            val uri = Uri.parse("https://wa.me/$waPhone?text=$encodedMsg")
            val intent = Intent(Intent.ACTION_VIEW, uri)
            startActivity(intent)
        } catch (t: Throwable) {
            Toast.makeText(this, "تعذر فتح واتساب: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showOrderDialog(order: OrderItem) {
        if (isFinishing || isDestroyed) return
        try {
            val statusLabel = when (order.status.lowercase().trim()) {
                "accepted", "confirmed", "preparing" -> "تم الاستلام وجاري التحضير"
                "ready", "handed_to_driver" -> "تم تسليم للمندوب"
                "completed", "done" -> "مكتمل"
                "cancelled", "canceled", "rejected", "refused" -> "تم الرفض"
                else -> "معلق (بانتظار الموافقة)"
            }

            val message = buildString {
                append("الزبون: ${order.customerName}\n")
                if (order.orderDateTime.isNotBlank()) append("الوقت والتاريخ: ${order.orderDateTime}\n")
                append("الحالة: $statusLabel\n")
                if (order.phone.isNotBlank()) append("الهاتف: ${order.phone}\n")
                if (order.total.isNotBlank()) append("الإجمالي: ${order.total}\n")
                if (order.details.isNotBlank()) append("التفاصيل:\n${order.details}")
            }.trim()

            val builder = AlertDialog.Builder(this)
                .setTitle("تفاصيل الطلب #${order.displayNumber}")
                .setMessage(message)

            when (order.status.lowercase().trim()) {
                "accepted", "confirmed", "preparing" -> {
                    builder.setPositiveButton("طباعة") { _, _ ->
                        printThermalReceipt(order)
                    }
                    builder.setNegativeButton("مكتمل") { _, _ ->
                        updateOrderStatus(order.id, "ready")
                    }
                }
                "ready", "handed_to_driver", "completed", "done" -> {
                    builder.setPositiveButton("طباعة") { _, _ ->
                        printThermalReceipt(order)
                    }
                }
                else -> {
                    builder.setPositiveButton("موافقة") { _, _ ->
                        updateOrderStatus(order.id, "preparing")
                    }
                    builder.setNegativeButton("رفض") { _, _ ->
                        updateOrderStatus(order.id, "cancelled")
                    }
                }
            }

            if (order.phone.isNotBlank()) {
                builder.setNeutralButton("واتساب") { _, _ ->
                    openWhatsAppChat(order)
                }
            } else {
                builder.setNeutralButton("إغلاق", null)
            }

            builder.show()
        } catch (t: Throwable) {
            Toast.makeText(this, "تعذر فتح تفاصيل الطلب: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun printThermalReceipt(order: OrderItem) {
        try {
            val safeDetails = order.details
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\n", "<br>")

            val dateTimeBlock = if (order.orderDateTime.isNotBlank()) {
                "<div><span class=\"bold\">الوقت والتاريخ:</span> ${order.orderDateTime}</div>"
            } else {
                ""
            }

            val phoneBlock = if (order.phone.isNotBlank()) {
                "<div><span class=\"bold\">الهاتف:</span> ${order.phone}</div>"
            } else {
                ""
            }

            val htmlReceipt = """
                <!DOCTYPE html>
                <html dir="rtl" lang="ar">
                <head>
                    <meta charset="UTF-8">
                    <style>
                        @page {
                            size: 58mm auto;
                            margin: 1mm;
                        }
                        * {
                            box-sizing: border-box;
                            word-wrap: break-word;
                            overflow-wrap: break-word;
                        }
                        body {
                            width: 56mm;
                            margin: 0 auto;
                            padding: 0 1mm 8mm 1mm;
                            font-family: Tahoma, Arial, sans-serif;
                            font-size: 11px;
                            line-height: 1.35;
                            color: #000;
                        }
                        .center { text-align: center; }
                        .bold { font-weight: bold; }
                        .title { font-size: 13px; font-weight: bold; margin-bottom: 2px; }
                        .hr { border-top: 1px dashed #000; margin: 4px 0; }
                        .total { font-size: 12px; font-weight: bold; margin-top: 4px; }
                    </style>
                </head>
                <body>
                    <div class="center title">فريش فرايز - Fresh Fries</div>
                    <div class="center bold">طلب رقم #${order.displayNumber}</div>
                    <div class="hr"></div>
                    <div><span class="bold">الزبون:</span> ${order.customerName}</div>
                    $dateTimeBlock
                    $phoneBlock
                    <div class="hr"></div>
                    <div>$safeDetails</div>
                    <div class="hr"></div>
                    <div class="total">الإجمالي: ${order.total}</div>
                    <div class="center" style="margin-top:6px;">شكراً لاختياركم فريش فرايز</div>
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
                val fullUrl = "$cleanBase$cleanPath?api_key=$apiKey"

                val url = URL(fullUrl)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10000
                    readTimeout = 10000
                    instanceFollowRedirects = true
                }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val bodyStr = if (stream != null) {
                    BufferedReader(InputStreamReader(stream, "UTF-8")).use { it.readText() }
                } else {
                    ""
                }

                if (code !in 200..299) {
                    mainHandler.post {
                        if (!isFinishing && !isDestroyed) {
                            tvStatus?.text = "خطأ سيرفر ($code)"
                        }
                    }
                    return@Thread
                }

                val parsedOrders = parseOrdersJson(bodyStr)
                val pendingOnlyIds = parsedOrders
                    .filter { it.status.equals("pending", ignoreCase = true) }
                    .map { it.id }
                    .toSet()
                val hasNewOrder = pendingOnlyIds.any { it !in knownPendingIds }
                knownPendingIds = pendingOnlyIds

                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    try {
                        if (hasNewOrder && pendingOnlyIds.isNotEmpty()) {
                            startContinuousAlarm()
                        } else if (pendingOnlyIds.isEmpty()) {
                            stopContinuousAlarm()
                        }

                        val existingById = allOrders.associateBy { it.id }
                        val enrichedServerOrders = parsedOrders.map { serverOrder ->
                            val prev = existingById[serverOrder.id]
                            val resolvedAcceptedAt = when {
                                serverOrder.acceptedAt.isNotBlank() -> serverOrder.acceptedAt
                                !prev?.acceptedAt.isNullOrBlank() -> prev!!.acceptedAt
                                serverOrder.status.lowercase().trim() in setOf("accepted", "confirmed", "preparing", "ready", "handed_to_driver", "completed", "done") -> currentBaghdadTimestamp()
                                else -> ""
                            }
                            val resolvedCompletedAt = when {
                                serverOrder.completedAt.isNotBlank() -> serverOrder.completedAt
                                !prev?.completedAt.isNullOrBlank() -> prev!!.completedAt
                                isCompletedOrder(serverOrder.status) -> currentBaghdadTimestamp()
                                else -> ""
                            }
                            serverOrder.copy(
                                acceptedAt = resolvedAcceptedAt,
                                completedAt = resolvedCompletedAt
                            )
                        }

                        val serverIds = enrichedServerOrders.map { it.id }.toSet()
                        val keptLocalActiveOrders = allOrders.filter { local ->
                            val st = local.status.lowercase().trim()
                            (st == "accepted" || st == "confirmed" || st == "preparing" || st == "ready" || st == "handed_to_driver" || st == "completed" || st == "done") &&
                                local.id !in serverIds
                        }

                        val mergedList = mutableListOf<OrderItem>()
                        mergedList.addAll(enrichedServerOrders)
                        for (local in keptLocalActiveOrders) {
                            if (mergedList.none { it.id == local.id }) {
                                mergedList.add(local)
                            }
                        }

                        allOrders.clear()
                        allOrders.addAll(mergedList)

                        val activeCount = allOrders.count { !isCompletedOrder(it.status) }
                        val completedCount = allOrders.count { isCompletedOrder(it.status) }
                        tvStatus?.text = "متصل - معلق: ${pendingOnlyIds.size} | نشط: $activeCount | مكتمل: $completedCount"

                        updateTabUiState()
                        refreshDisplayedOrders()
                    } catch (t: Throwable) {
                        stopContinuousAlarm()
                        tvStatus?.text = "خطأ عرض البيانات: ${t.message}"
                    }
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        tvStatus?.text = "تعذر الاتصال بالسيرفر: ${t.message}"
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

    private fun extractDateTimeFromDetails(rawDetails: String): Pair<String, String> {
        if (rawDetails.isBlank()) return "" to ""
        val lines = rawDetails.lines()
        var foundDateTime = ""
        val remainingLines = mutableListOf<String>()

        for (line in lines) {
            val trimmedLine = line.trim()
            if (foundDateTime.isBlank() && (trimmedLine.startsWith("الوقت:") || trimmedLine.startsWith("التاريخ:") || trimmedLine.startsWith("الوقت والتاريخ:"))) {
                foundDateTime = trimmedLine
                    .removePrefix("الوقت والتاريخ:")
                    .removePrefix("الوقت:")
                    .removePrefix("التاريخ:")
                    .trim()
            } else {
                remainingLines.add(line)
            }
        }

        return foundDateTime to remainingLines.joinToString("\n").trim()
    }

    private fun parseOrdersJson(jsonText: String): List<OrderItem> {
        val result = mutableListOf<OrderItem>()
        if (jsonText.isBlank()) return result

        val trimmed = jsonText.trim()
        val array: JSONArray = if (trimmed.startsWith("[")) {
            JSONArray(trimmed)
        } else {
            val rootObj = JSONObject(trimmed)
            when {
                rootObj.has("orders") && rootObj.optJSONArray("orders") != null -> rootObj.getJSONArray("orders")
                rootObj.has("data") && rootObj.optJSONArray("data") != null -> rootObj.getJSONArray("data")
                else -> JSONArray()
            }
        }

        for (i in 0 until array.length()) {
            val itemObj = array.optJSONObject(i) ?: continue
            val id = itemObj.opt("id")?.toString() ?: "${i + 1}"
            val rawDisplay = itemObj.opt("display_number")?.toString()
                ?: itemObj.opt("order_id")?.toString()
                ?: id
            val displayNumber = if (rawDisplay.isBlank() || rawDisplay == "0" || rawDisplay.equals("null", ignoreCase = true)) {
                id
            } else {
                rawDisplay
            }
            val customerName = itemObj.opt("customer_name")?.toString()
                ?: itemObj.opt("name")?.toString()
                ?: "زبون"
            val phone = itemObj.opt("phone")?.toString().orEmpty()
            val total = itemObj.opt("total")?.toString() ?: "0"
            val rawDetails = itemObj.opt("details")?.toString()
                ?: itemObj.opt("items")?.toString()
                ?: ""
            val status = itemObj.opt("status")?.toString() ?: "pending"

            val jsonDateTime = listOf("created_at", "order_time", "datetime", "time", "date")
                .mapNotNull { key ->
                    val v = itemObj.opt(key)?.toString()?.trim()
                    if (!v.isNullOrBlank() && !v.equals("null", ignoreCase = true)) v else null
                }
                .firstOrNull()
                .orEmpty()

            val acceptedAt = listOf("accepted_at", "preparing_at", "started_at")
                .mapNotNull { key ->
                    val v = itemObj.opt(key)?.toString()?.trim()
                    if (!v.isNullOrBlank() && !v.equals("null", ignoreCase = true)) v else null
                }
                .firstOrNull()
                .orEmpty()

            val completedAt = listOf("completed_at", "delivered_at", "ready_at", "updated_at")
                .mapNotNull { key ->
                    val v = itemObj.opt(key)?.toString()?.trim()
                    if (!v.isNullOrBlank() && !v.equals("null", ignoreCase = true)) v else null
                }
                .firstOrNull()
                .orEmpty()

            val (extractedDt, cleanedDetails) = extractDateTimeFromDetails(rawDetails)
            val finalDateTime = if (jsonDateTime.isNotBlank()) jsonDateTime else extractedDt
            val finalDetails = if (jsonDateTime.isNotBlank()) rawDetails else cleanedDetails

            result.add(
                OrderItem(
                    id = id,
                    displayNumber = displayNumber,
                    customerName = customerName,
                    phone = phone,
                    total = total,
                    details = finalDetails,
                    status = status,
                    orderDateTime = finalDateTime,
                    acceptedAt = acceptedAt,
                    completedAt = completedAt
                )
            )
        }
        return result
    }

    private fun boostAlarmVolume() {
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, maxVol, 0)
        } catch (_: Throwable) {
        }
    }

    private fun startContinuousAlarm() {
        if (isFinishing || isDestroyed) return
        boostAlarmVolume()
        if (isAlarmPlaying) {
            btnStopAlarm?.visibility = View.VISIBLE
            return
        }
        try {
            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

            if (alarmUri == null) {
                Toast.makeText(this, "طلب جديد وصل", Toast.LENGTH_SHORT).show()
                return
            }

            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(this@MainActivity, alarmUri)
                setVolume(1.0f, 1.0f)
                isLooping = true
                setOnErrorListener { _, _, _ ->
                    stopContinuousAlarm()
                    true
                }
                prepare()
                start()
            }

            mediaPlayer = player
            isAlarmPlaying = true
            btnStopAlarm?.visibility = View.VISIBLE
        } catch (_: Throwable) {
            stopContinuousAlarm()
            Toast.makeText(this, "طلب جديد وصل", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopContinuousAlarm() {
        try {
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        } catch (_: Throwable) {
        } finally {
            mediaPlayer = null
            isAlarmPlaying = false
            if (!isFinishing && !isDestroyed) {
                btnStopAlarm?.visibility = View.GONE
            }
        }
    }

    private fun updateOrderStatus(orderId: String, newStatus: String) {
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val cleanBase = baseUrl.trimEnd('/')
                val cleanPath = if (updateOrderEndpoint.startsWith("/")) updateOrderEndpoint else "/$updateOrderEndpoint"
                val url = URL("$cleanBase$cleanPath")

                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 10000
                    readTimeout = 10000
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                }

                val postData = "api_key=" + URLEncoder.encode(apiKey, "UTF-8") +
                    "&order_id=" + URLEncoder.encode(orderId, "UTF-8") +
                    "&status=" + URLEncoder.encode(newStatus, "UTF-8")

                OutputStreamWriter(conn.outputStream, "UTF-8").use { writer ->
                    writer.write(postData)
                    writer.flush()
                }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val bodyText = if (stream != null) {
                    BufferedReader(InputStreamReader(stream, "UTF-8")).use { it.readText() }
                } else {
                    ""
                }

                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    if (code in 200..299 && bodyText.contains("\"success\":true")) {
                        val serverNotif = try {
                            JSONObject(bodyText).optString("customer_notification", "")
                        } catch (_: Throwable) {
                            ""
                        }

                        val fallbackNotif = when (newStatus) {
                            "accepted", "preparing" -> "تم الاستلام وجاري التحضير"
                            "ready" -> "تم تسليم للمندوب"
                            else -> "تم الرفض"
                        }

                        val finalNotif = if (serverNotif.isNotBlank()) serverNotif else fallbackNotif
                        Toast.makeText(
                            this@MainActivity,
                            "إشعار الزبون: $finalNotif",
                            Toast.LENGTH_SHORT
                        ).show()

                        val nowStr = currentBaghdadTimestamp()
                        val idx = allOrders.indexOfFirst { it.id == orderId }
                        if (idx != -1) {
                            val currentItem = allOrders[idx]
                            if (newStatus.equals("cancelled", ignoreCase = true)) {
                                allOrders.removeAt(idx)
                            } else {
                                val nextAcceptedAt = if (newStatus in setOf("accepted", "confirmed", "preparing") && currentItem.acceptedAt.isBlank()) {
                                    nowStr
                                } else {
                                    currentItem.acceptedAt
                                }
                                val nextCompletedAt = if (isCompletedOrder(newStatus) && currentItem.completedAt.isBlank()) {
                                    nowStr
                                } else {
                                    currentItem.completedAt
                                }
                                allOrders[idx] = currentItem.copy(
                                    status = newStatus,
                                    acceptedAt = nextAcceptedAt,
                                    completedAt = nextCompletedAt
                                )
                            }
                            updateTabUiState()
                            refreshDisplayedOrders()
                        }

                        knownPendingIds = knownPendingIds - orderId
                        if (knownPendingIds.isEmpty()) {
                            stopContinuousAlarm()
                        }
                    } else {
                        val shortReply = bodyText.trim().take(120)
                        Toast.makeText(
                            this@MainActivity,
                            "فشل التحديث ($code): ${if (shortReply.isNotEmpty()) shortReply else "رد فارغ"}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(
                            this@MainActivity,
                            "خطأ اتصال: ${t.message ?: "غير معروف"}",
                            Toast.LENGTH_LONG
                        ).show()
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
