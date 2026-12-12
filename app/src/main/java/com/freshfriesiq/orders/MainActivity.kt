package com.freshfriesiq.orders

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.widget.LinearLayout
import android.widget.ScrollView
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
    val completedAt: String = "",
    val latitude: String = "",
    val longitude: String = "",
    val locationUrl: String = "",
    val dispatchStatus: String = "",
    val driverName: String = "",
    val driverPhone: String = "",
    val vehicleType: String = "",
    val driverLat: String = "",
    val driverLng: String = "",
    val isInsulated: Int = 1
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
        adapter?.stopTicker()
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

    private fun openWhatsAppChat(order: OrderItem) {
        try {
            val waPhone = normalizeIraqPhone(order.phone)
            if (waPhone.isBlank()) {
                Toast.makeText(this, "رقم هاتف الزبون غير متوفر", Toast.LENGTH_SHORT).show()
                return
            }

            val locUrl = resolveLocationUrl(order)
            val message = buildString {
                append("مرحباً ${order.customerName}،\n")
                append("بخصوص طلبك رقم #${order.displayNumber} من فريش فرايز.\n")
                if (order.orderDateTime.isNotBlank()) append("الوقت والتاريخ: ${order.orderDateTime}\n")
                if (order.total.isNotBlank()) append("الإجمالي: ${order.total}\n")
                if (locUrl.isNotBlank()) append("موقع التوصيل: $locUrl\n")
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

    private fun shouldHideFromOrderDialog(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return true
        }

        val lower = trimmed.lowercase(Locale.ROOT)
        val hiddenPrefixes = listOf(
            "الحالة",
            "رابط الموقع",
            "الموقع",
            "موقع التوصيل",
            "الإحداثيات",
            "الاحداثيات",
            "ملاحظات",
            "ملاحظة",
            "الوقت والتاريخ",
            "الوقت",
            "التاريخ",
            "الأصناف",
            "الاصناف"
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
                    textSize = if (isLast) 17f else 15.5f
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

    private fun showOrderDialog(order: OrderItem) {
        if (isFinishing || isDestroyed) return
        try {
            val sections = splitDetailsIntoSections(order.details)
            var orderTimeOnce = order.orderDateTime.trim()
            val cleanedItemLines = mutableListOf<String>()

            for (rawLine in order.details.lines()) {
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

            val customerLines = mutableListOf<String>().apply {
                add("الزبون: ${order.customerName}")
                if (orderTimeOnce.isNotBlank()) add("وقت الطلب: $orderTimeOnce")
                if (order.phone.isNotBlank()) add("الهاتف: ${order.phone}")
                for (cLine in sections.extraCustomerLines) {
                    if (!shouldHideFromOrderDialog(cLine)) add(cLine)
                }
            }

            val itemLines = if (cleanedItemLines.isNotEmpty()) {
                cleanedItemLines
            } else {
                listOf("لا توجد أصناف إضافية")
            }

            val billingLines = mutableListOf<String>().apply {
                for ((label, value) in sections.billingLines) {
                    if (shouldHideFromOrderDialog(label) || shouldHideFromOrderDialog(value)) continue
                    if (value.isNotBlank()) {
                        add("$label: $value")
                    } else {
                        add(label)
                    }
                }
                if (order.total.isNotBlank()) {
                    add("المجموع النهائي: ${order.total}")
                }
            }

            val dispatchLabel = when {
                order.driverName.isNotBlank() || order.dispatchStatus.lowercase().trim() in setOf("accepted", "picked_up", "delivered") -> {
                    val dName = if (order.driverName.isNotBlank()) order.driverName else "سائق"
                    "تم تعيين سائق: $dName"
                }
                order.dispatchStatus.equals("searching", ignoreCase = true) ||
                    order.status.lowercase().trim() in setOf("accepted", "confirmed", "preparing") -> {
                    if (order.isInsulated == 1) "جاري البحث عن سائق (توصيل معزول)" else "جاري البحث عن سائق"
                }
                else -> ""
            }

            val driverLines = mutableListOf<String>().apply {
                if (dispatchLabel.isNotBlank()) add("الحالة: $dispatchLabel")
                if (order.driverName.isNotBlank()) add("اسم السائق: ${order.driverName}")
                if (order.driverPhone.isNotBlank()) add("هاتف السائق: ${order.driverPhone}")
                if (order.vehicleType.isNotBlank()) add("المركبة: ${order.vehicleType}")
                if (order.driverLat.isNotBlank() && order.driverLng.isNotBlank()) {
                    add("موقع السائق: ${order.driverLat}, ${order.driverLng}")
                }
            }

            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(20, 20, 20, 10)
                addView(createReceiptBox(this@MainActivity, "تفاصيل الزبون", customerLines))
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

            val driverTrackUrl = if (order.driverLat.isNotBlank() && order.driverLng.isNotBlank()) {
                "https://www.google.com/maps/search/?api=1&query=${order.driverLat.trim()},${order.driverLng.trim()}"
            } else {
                ""
            }
            val locUrl = resolveLocationUrl(order)

            val builder = AlertDialog.Builder(this)
                .setTitle("طلب رقم #${order.displayNumber}")
                .setView(scrollView)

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

            if (driverTrackUrl.isNotBlank()) {
                builder.setNeutralButton("تتبع السائق") { _, _ ->
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(driverTrackUrl)))
                }
            } else if (order.phone.isNotBlank()) {
                builder.setNeutralButton("واتساب") { _, _ ->
                    openWhatsAppChat(order)
                }
            } else if (locUrl.isNotBlank()) {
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

        val lower = normalized.lowercase(Locale.ROOT)
        if (
            lower.startsWith("كود التتبع") ||
            lower.startsWith("tracking_code") ||
            lower.startsWith("tracking code") ||
            lower.startsWith("الموقع") ||
            lower.startsWith("موقع التوصيل") ||
            lower.startsWith("رابط الموقع") ||
            lower.startsWith("الإحداثيات") ||
            lower.startsWith("الاحداثيات") ||
            lower.startsWith("الوقت") ||
            lower.startsWith("التاريخ") ||
            lower.startsWith("الوقت والتاريخ") ||
            lower.startsWith("الأصناف") ||
            lower.startsWith("الاصناف") ||
            lower.startsWith("ملاحظات") ||
            lower.startsWith("ملاحظة")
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
        val itemsList = mutableListOf<String>()
        val billingLines = mutableListOf<Pair<String, String>>()
        val extraCustomerLines = mutableListOf<String>()

        val billingKeywords = listOf(
            "توصيل", "التوصيل", "كروة", "الكروة", "أجرة", "اجرة",
            "خصم", "الخصم", "كوبون", "الكوبون", "حساب الطلبات",
            "مجموع الأصناف", "مجموع الاصناف", "المجموع الفرعي", "المجموع النهائي", "الإجمالي"
        )
        val customerKeywords = listOf("عنوان", "العنوان", "منطقة", "المنطقة", "شارع", "الشارع")

        for (rawLine in rawDetails.lines()) {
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

            val matchedCustomer = customerKeywords.any { kw ->
                line.startsWith("$kw:") || line.startsWith("$kw :") || line.startsWith(kw)
            }
            if (matchedCustomer) {
                extraCustomerLines.add(line)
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
            val sections = splitDetailsIntoSections(order.details)
            val orderTimeHtml = if (order.orderDateTime.isNotBlank()) {
                "<div class=\"order-time\">${escapeHtml(order.orderDateTime)}</div>"
            } else {
                ""
            }

            val customerRowsHtml = buildString {
                append("<div class=\"line\"><span class=\"bold\">الزبون:</span> ${escapeHtml(order.customerName)}</div>")
                if (order.phone.isNotBlank()) {
                    append("<div class=\"line\"><span class=\"bold\">الهاتف:</span> ${escapeHtml(order.phone)}</div>")
                }
                for (cLine in sections.extraCustomerLines) {
                    append("<div class=\"line\">${escapeHtml(cLine)}</div>")
                }
            }

            val billingRowsHtml = buildString {
                for ((label, value) in sections.billingLines) {
                    if (value.isNotBlank()) {
                        append("<div class=\"calc-row\"><span>${escapeHtml(label)}</span><span class=\"bold\">${escapeHtml(value)}</span></div>")
                    } else {
                        append("<div class=\"calc-row\"><span>${escapeHtml(label)}</span><span></span></div>")
                    }
                }
                append("<div class=\"grand-total\"><span>المجموع النهائي:</span><span>${escapeHtml(order.total)}</span></div>")
            }

            val htmlReceipt = """
                <!DOCTYPE html>
                <html dir="rtl" lang="ar">
                <head>
                    <meta charset="UTF-8">
                    <style>
                        * {
                            box-sizing: border-box;
                            word-wrap: break-word;
                            overflow-wrap: break-word;
                        }
                        @page {
                            margin: 0;
                        }
                        html, body {
                            width: 100%;
                            max-width: 100%;
                            margin: 0;
                            padding: 2px 2px 10mm 2px;
                            font-family: Tahoma, Arial, sans-serif;
                            font-size: 13.5px;
                            font-weight: 700;
                            line-height: 1.5;
                            color: #000;
                        }
                        .header {
                            width: 100%;
                            text-align: center;
                            padding-bottom: 6px;
                            margin-bottom: 8px;
                            border-bottom: 2px solid #000;
                        }
                        .brand {
                            font-size: 16.5px;
                            font-weight: 900;
                        }
                        .order-time {
                            font-size: 12.5px;
                            font-weight: 800;
                            margin-top: 3px;
                        }
                        .order-num {
                            font-size: 14.5px;
                            font-weight: 900;
                            margin-top: 2px;
                        }
                        .section-box {
                            width: 100%;
                            border: 1.5px solid #000;
                            border-radius: 5px;
                            padding: 6px;
                            margin-bottom: 8px;
                        }
                        .section-title {
                            font-size: 14px;
                            font-weight: 900;
                            padding-bottom: 4px;
                            margin-bottom: 5px;
                            border-bottom: 1.5px dashed #000;
                        }
                        .line {
                            margin-bottom: 3px;
                            font-size: 13px;
                        }
                        .line:last-child {
                            margin-bottom: 0;
                        }
                        .bold {
                            font-weight: 900;
                        }
                        .item-row {
                            padding: 4px 0;
                            border-bottom: 1px dashed #444;
                            font-size: 13.5px;
                            font-weight: 800;
                        }
                        .item-row:last-child {
                            border-bottom: none;
                            padding-bottom: 0;
                        }
                        .calc-row {
                            display: flex;
                            justify-content: space-between;
                            gap: 6px;
                            padding: 3px 0;
                            font-size: 13px;
                        }
                        .grand-total {
                            display: flex;
                            justify-content: space-between;
                            gap: 6px;
                            font-size: 15px;
                            font-weight: 900;
                            margin-top: 5px;
                            padding-top: 5px;
                            border-top: 2px solid #000;
                        }
                        .footer {
                            width: 100%;
                            text-align: center;
                            font-size: 13px;
                            font-weight: 800;
                            margin-top: 6px;
                        }
                    </style>
                </head>
                <body>
                    <div class="header">
                        <div class="brand">فريش فرايز - Fresh Fries</div>
                        $orderTimeHtml
                        <div class="order-num">طلب رقم #${escapeHtml(order.displayNumber)}</div>
                    </div>

                    <div class="section-box">
                        <div class="section-title">تفاصيل الزبون</div>
                        $customerRowsHtml
                    </div>

                    <div class="section-box">
                        <div class="section-title">تفاصيل الطلب</div>
                        ${sections.itemsHtml}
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

    private fun cleanOptString(obj: JSONObject, keys: List<String>): String {
        for (k in keys) {
            if (obj.has(k) && !obj.isNull(k)) {
                val v = obj.opt(k)?.toString()?.trim().orEmpty()
                if (v.isNotBlank() && !v.equals("null", ignoreCase = true)) {
                    return v
                }
            }
        }
        return ""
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

            val jsonDateTime = cleanOptString(itemObj, listOf("created_at", "order_time", "datetime", "time", "date"))
            val acceptedAt = cleanOptString(itemObj, listOf("accepted_at", "preparing_at", "started_at"))
            val completedAt = cleanOptString(itemObj, listOf("completed_at", "delivered_at", "ready_at", "updated_at"))
            val latitude = cleanOptString(itemObj, listOf("latitude", "lat"))
            val longitude = cleanOptString(itemObj, listOf("longitude", "lng", "lon"))
            val locationUrl = cleanOptString(itemObj, listOf("location_url", "maps_url", "google_maps_url", "map_url"))
            val dispatchStatus = cleanOptString(itemObj, listOf("dispatch_status"))
            val driverName = cleanOptString(itemObj, listOf("driver_name"))
            val driverPhone = cleanOptString(itemObj, listOf("driver_phone"))
            val vehicleType = cleanOptString(itemObj, listOf("vehicle_type"))
            val driverLat = cleanOptString(itemObj, listOf("driver_lat"))
            val driverLng = cleanOptString(itemObj, listOf("driver_lng"))
            val isInsulated = itemObj.optInt("is_insulated", 1)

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
                    completedAt = completedAt,
                    latitude = latitude,
                    longitude = longitude,
                    locationUrl = locationUrl,
                    dispatchStatus = dispatchStatus,
                    driverName = driverName,
                    driverPhone = driverPhone,
                    vehicleType = vehicleType,
                    driverLat = driverLat,
                    driverLng = driverLng,
                    isInsulated = isInsulated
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
                                val nextDispatchStatus = if (newStatus in setOf("accepted", "confirmed", "preparing") && currentItem.dispatchStatus.isBlank()) {
                                    "searching"
                                } else {
                                    currentItem.dispatchStatus
                                }
                                allOrders[idx] = currentItem.copy(
                                    status = newStatus,
                                    acceptedAt = nextAcceptedAt,
                                    completedAt = nextCompletedAt,
                                    dispatchStatus = nextDispatchStatus
                                )
                            }
                            updateTabUiState()
                            refreshDisplayedOrders()
                        }
                    } else {
                        Toast.makeText(
                            this@MainActivity,
                            "تعذر تحديث حالة الطلب",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(
                            this@MainActivity,
                            "خطأ أثناء التحديث: ${t.message}",
                            Toast.LENGTH_SHORT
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
