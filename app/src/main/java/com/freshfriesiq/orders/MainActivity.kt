package com.freshfriesiq.orders

import android.media.MediaPlayer
import android.media.RingtoneManager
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

data class OrderItem(
    val id: String,
    val customerName: String,
    val phone: String,
    val total: String,
    val details: String,
    val status: String = "pending"
)

class MainActivity : AppCompatActivity() {

    private val baseUrl = "https://freshfriesiq.com"
    private val ordersEndpoint = "/api_get_pending_orders.php"
    private val updateOrderEndpoint = "/api_update_order.php"
    private val apiKey = "speedlink147"
    private val pollIntervalMs = 5000L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ordersList = mutableListOf<OrderItem>()
    private var adapter: OrdersAdapter? = null

    private var tvStatus: TextView? = null
    private var btnStopAlarm: Button? = null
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
                tvStatus?.text = "خطأ مؤقت: ${t.javaClass.simpleName}: ${t.message}"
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
            rvOrders = findViewById(R.id.rvOrders)

            val ordersAdapter = OrdersAdapter(
                orders = ordersList,
                onViewClick = { order -> showOrderDialog(order) },
                onConfirmClick = { order -> updateOrderStatus(order.id, "accepted") },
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

            tvStatus?.text = "تم تحميل الواجهة - جاري الفحص..."
        } catch (t: Throwable) {
            Toast.makeText(this, "خطأ تهيئة: ${t.javaClass.simpleName}: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        try {
            mainHandler.removeCallbacks(pollRunnable)
            mainHandler.postDelayed(pollRunnable, 1200L)
        } catch (t: Throwable) {
            tvStatus?.text = "خطأ onResume: ${t.message}"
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

    private fun showOrderDialog(order: OrderItem) {
        if (isFinishing || isDestroyed) return
        try {
            val message = buildString {
                append("الزبون: ${order.customerName}\n")
                append("الحالة: ${order.status}\n")
                if (order.phone.isNotBlank()) append("الهاتف: ${order.phone}\n")
                if (order.total.isNotBlank()) append("الإجمالي: ${order.total}\n")
                if (order.details.isNotBlank()) append("التفاصيل:\n${order.details}")
            }.trim()

            val builder = AlertDialog.Builder(this)
                .setTitle("تفاصيل الطلب #${order.id}")
                .setMessage(message)

            when (order.status.lowercase().trim()) {
                "accepted", "confirmed", "preparing" -> {
                    builder.setPositiveButton("جاهز") { _, _ ->
                        updateOrderStatus(order.id, "ready")
                    }
                    builder.setNegativeButton("رفض") { _, _ ->
                        updateOrderStatus(order.id, "cancelled")
                    }
                }
                "ready", "completed", "done" -> {
                    builder.setPositiveButton("طباعة") { _, _ ->
                        printThermalReceipt(order)
                    }
                }
                else -> {
                    builder.setPositiveButton("موافقة") { _, _ ->
                        updateOrderStatus(order.id, "accepted")
                    }
                    builder.setNegativeButton("رفض") { _, _ ->
                        updateOrderStatus(order.id, "cancelled")
                    }
                }
            }

            builder.setNeutralButton("إغلاق", null).show()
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
                    <div class="center bold">طلب رقم #${order.id} - جاهز</div>
                    <div class="hr"></div>
                    <div><span class="bold">الزبون:</span> ${order.customerName}</div>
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
                        val jobName = "FreshFries_Order_${order.id}"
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
        tvStatus?.text = "بدء الفحص..."

        Thread {
            var conn: HttpURLConnection? = null
            try {
                val cleanBase = baseUrl.trimEnd('/')
                val cleanPath = if (ordersEndpoint.startsWith("/")) ordersEndpoint else "/$ordersEndpoint"
                val url = URL("$cleanBase$cleanPath?api_key=$apiKey")

                mainHandler.post {
                    if (!isFinishing && !isDestroyed) tvStatus?.text = "جاري فتح اتصال السيرفر..."
                }

                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10000
                    readTimeout = 10000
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
                            tvStatus?.text = "رد السيرفر ($code): ${bodyStr.take(60)}"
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
                        tvStatus?.text = "متصل - معلق: ${pendingOnlyIds.size} (الكل: ${parsedOrders.size})"

                        if (hasNewOrder && pendingOnlyIds.isNotEmpty()) {
                            startContinuousAlarm()
                        } else if (pendingOnlyIds.isEmpty()) {
                            stopContinuousAlarm()
                        }

                        ordersList.clear()
                        ordersList.addAll(parsedOrders)
                        adapter?.notifyDataSetChanged()
                    } catch (t: Throwable) {
                        stopContinuousAlarm()
                        tvStatus?.text = "خطأ عرض (${t.javaClass.simpleName}): ${t.message}"
                    }
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        tvStatus?.text = "خطأ اتصال (${t.javaClass.simpleName}): ${t.message}"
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
            val customerName = itemObj.opt("customer_name")?.toString()
                ?: itemObj.opt("name")?.toString()
                ?: "زبون"
            val phone = itemObj.opt("phone")?.toString().orEmpty()
            val total = itemObj.opt("total")?.toString() ?: "0"
            val details = itemObj.opt("details")?.toString()
                ?: itemObj.opt("items")?.toString()
                ?: ""
            val status = itemObj.opt("status")?.toString() ?: "pending"

            result.add(
                OrderItem(
                    id = id,
                    customerName = customerName,
                    phone = phone,
                    total = total,
                    details = details,
                    status = status
                )
            )
        }
        return result
    }

    private fun startContinuousAlarm() {
        if (isFinishing || isDestroyed) return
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

            val player = MediaPlayer()
            player.setDataSource(this@MainActivity, alarmUri)
            player.isLooping = true
            player.prepare()
            player.start()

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
                        val msg = when (newStatus) {
                            "accepted" -> "تم قبول الطلب وهو قيد التجهيز"
                            "ready" -> "تم تحديد الطلب كجاهز ويمكن طباعته"
                            else -> "تم إلغاء الطلب"
                        }
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                        fetchPendingOrders()
                    } else {
                        Toast.makeText(this@MainActivity, "تعذر تحديث الطلب", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Throwable) {
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this@MainActivity, "فشل الاتصال بالسيرفر", Toast.LENGTH_SHORT).show()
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
}package com.freshfriesiq.orders

import android.media.MediaPlayer
import android.media.RingtoneManager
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
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class OrderItem(
    val id: String,
    val customerName: String,
    val phone: String,
    val total: String,
    val details: String,
    val status: String = "pending"
)

class MainActivity : AppCompatActivity() {

    private val baseUrl = "https://freshfriesiq.com"
    private val ordersEndpoint = "/api_get_pending_orders.php"
    private val updateOrderEndpoint = "/api_update_order.php"
    private val apiKey = "speedlink147"
    private val pollIntervalMs = 5000L

    private var client: OkHttpClient? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ordersList = mutableListOf<OrderItem>()
    private var adapter: OrdersAdapter? = null

    private var tvStatus: TextView? = null
    private var btnStopAlarm: Button? = null
    private var rvOrders: RecyclerView? = null

    private var mediaPlayer: MediaPlayer? = null
    private var isAlarmPlaying = false
    private var knownPendingIds = setOf<String>()

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            try {
                fetchPendingOrders()
            } catch (t: Throwable) {
                tvStatus?.text = "خطأ مؤقت: ${t.javaClass.simpleName}: ${t.message}"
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
            rvOrders = findViewById(R.id.rvOrders)

            val ordersAdapter = OrdersAdapter(
                orders = ordersList,
                onViewClick = { order -> showOrderDialog(order) },
                onConfirmClick = { order -> updateOrderStatus(order.id, "accepted") },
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

            tvStatus?.text = "تم تحميل الواجهة - جاري الفحص..."
        } catch (t: Throwable) {
            Toast.makeText(this, "خطأ تهيئة: ${t.javaClass.simpleName}: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        try {
            mainHandler.removeCallbacks(pollRunnable)
            mainHandler.postDelayed(pollRunnable, 1200L)
        } catch (t: Throwable) {
            tvStatus?.text = "خطأ onResume: ${t.message}"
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

    private fun showOrderDialog(order: OrderItem) {
        if (isFinishing || isDestroyed) return
        try {
            val message = buildString {
                append("الزبون: ${order.customerName}\n")
                append("الحالة: ${order.status}\n")
                if (order.phone.isNotBlank()) append("الهاتف: ${order.phone}\n")
                if (order.total.isNotBlank()) append("الإجمالي: ${order.total}\n")
                if (order.details.isNotBlank()) append("التفاصيل:\n${order.details}")
            }.trim()

            val builder = AlertDialog.Builder(this)
                .setTitle("تفاصيل الطلب #${order.id}")
                .setMessage(message)

            when (order.status.lowercase().trim()) {
                "accepted", "confirmed", "preparing" -> {
                    builder.setPositiveButton("جاهز") { _, _ ->
                        updateOrderStatus(order.id, "ready")
                    }
                    builder.setNegativeButton("رفض") { _, _ ->
                        updateOrderStatus(order.id, "cancelled")
                    }
                }
                "ready", "completed", "done" -> {
                    builder.setPositiveButton("طباعة") { _, _ ->
                        printThermalReceipt(order)
                    }
                }
                else -> {
                    builder.setPositiveButton("موافقة") { _, _ ->
                        updateOrderStatus(order.id, "accepted")
                    }
                    builder.setNegativeButton("رفض") { _, _ ->
                        updateOrderStatus(order.id, "cancelled")
                    }
                }
            }

            builder.setNeutralButton("إغلاق", null).show()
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
                    <div class="center bold">طلب رقم #${order.id} - جاهز</div>
                    <div class="hr"></div>
                    <div><span class="bold">الزبون:</span> ${order.customerName}</div>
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
                        val jobName = "FreshFries_Order_${order.id}"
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
        try {
            tvStatus?.text = "جاري تجهيز طلب الشبكة..."
            val httpClient = client ?: OkHttpClient().also { client = it }
            val cleanBase = baseUrl.trimEnd('/')
            val cleanPath = if (ordersEndpoint.startsWith("/")) ordersEndpoint else "/$ordersEndpoint"
            val url = "$cleanBase$cleanPath?api_key=$apiKey"

            val request = Request.Builder()
                .url(url)
                .get()
                .build()

            tvStatus?.text = "جاري إرسال الطلب للسيرفر..."
            httpClient.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    mainHandler.post {
                        if (!isFinishing && !isDestroyed) {
                            tvStatus?.text = "فشل شبكة: ${e.javaClass.simpleName}: ${e.message}"
                        }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val code = response.code
                        val bodyStr = response.use { it.body?.string().orEmpty() }

                        if (!response.isSuccessful) {
                            mainHandler.post {
                                if (!isFinishing && !isDestroyed) {
                                    val snippet = bodyStr.take(60).replace("\n", " ")
                                    tvStatus?.text = "خطأ سيرفر ($code): $snippet"
                                }
                            }
                            return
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
                                tvStatus?.text = "متصل - معلق: ${pendingOnlyIds.size} (الكل: ${parsedOrders.size})"

                                if (hasNewOrder && pendingOnlyIds.isNotEmpty()) {
                                    startContinuousAlarm()
                                } else if (pendingOnlyIds.isEmpty()) {
                                    stopContinuousAlarm()
                                }

                                ordersList.clear()
                                ordersList.addAll(parsedOrders)
                                adapter?.notifyDataSetChanged()
                            } catch (t: Throwable) {
                                stopContinuousAlarm()
                                tvStatus?.text = "خطأ عرض (${t.javaClass.simpleName}): ${t.message}"
                            }
                        }
                    } catch (t: Throwable) {
                        mainHandler.post {
                            if (!isFinishing && !isDestroyed) {
                                val snippet = bodyStrSafe(response).take(80).replace("\n", " ")
                                tvStatus?.text = "خطأ رد/JSON (${t.javaClass.simpleName}): ${t.message} | $snippet"
                            }
                        }
                    }
                }
            })
        } catch (t: Throwable) {
            tvStatus?.text = "خطأ OkHttp (${t.javaClass.simpleName}): ${t.message}"
        }
    }

    private fun bodyStrSafe(response: Response): String {
        return try {
            response.body?.string().orEmpty()
        } catch (_: Throwable) {
            ""
        }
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
            val customerName = itemObj.opt("customer_name")?.toString()
                ?: itemObj.opt("name")?.toString()
                ?: "زبون"
            val phone = itemObj.opt("phone")?.toString().orEmpty()
            val total = itemObj.opt("total")?.toString() ?: "0"
            val details = itemObj.opt("details")?.toString()
                ?: itemObj.opt("items")?.toString()
                ?: ""
            val status = itemObj.opt("status")?.toString() ?: "pending"

            result.add(
                OrderItem(
                    id = id,
                    customerName = customerName,
                    phone = phone,
                    total = total,
                    details = details,
                    status = status
                )
            )
        }
        return result
    }

    private fun startContinuousAlarm() {
        if (isFinishing || isDestroyed) return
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

            val player = MediaPlayer()
            player.setDataSource(this@MainActivity, alarmUri)
            player.isLooping = true
            player.prepare()
            player.start()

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
        try {
            val httpClient = client ?: OkHttpClient().also { client = it }
            val cleanBase = baseUrl.trimEnd('/')
            val cleanPath = if (updateOrderEndpoint.startsWith("/")) updateOrderEndpoint else "/$updateOrderEndpoint"
            val url = "$cleanBase$cleanPath"

            val formBody = FormBody.Builder()
                .add("api_key", apiKey)
                .add("order_id", orderId)
                .add("status", newStatus)
                .build()

            val request = Request.Builder()
                .url(url)
                .post(formBody)
                .build()

            httpClient.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    mainHandler.post {
                        if (!isFinishing && !isDestroyed) {
                            Toast.makeText(this@MainActivity, "فشل الاتصال بالسيرفر", Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    val bodyText = try {
                        response.use { it.body?.string().orEmpty() }
                    } catch (_: Throwable) {
                        ""
                    }
                    mainHandler.post {
                        if (isFinishing || isDestroyed) return@post
                        if (response.isSuccessful && bodyText.contains("\"success\":true")) {
                            val msg = when (newStatus) {
                                "accepted" -> "تم قبول الطلب وهو قيد التجهيز"
                                "ready" -> "تم تحديد الطلب كجاهز ويمكن طباعته"
                                else -> "تم إلغاء الطلب"
                            }
                            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                            fetchPendingOrders()
                        } else {
                            Toast.makeText(this@MainActivity, "تعذر تحديث الطلب", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            })
        } catch (_: Throwable) {
            Toast.makeText(this, "تعذر إرسال تحديث الطلب", Toast.LENGTH_SHORT).show()
        }
    }
}
