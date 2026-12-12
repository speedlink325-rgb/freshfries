package com.freshfriesiq.orders

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max

class OrdersAdapter(
    private val orders: List<OrderItem>,
    private val onViewClick: (OrderItem) -> Unit,
    private val onWhatsAppClick: (OrderItem) -> Unit,
    private val onConfirmClick: (OrderItem) -> Unit,
    private val onReadyClick: (OrderItem) -> Unit,
    private val onCancelClick: (OrderItem) -> Unit,
    private val onPrintClick: (OrderItem) -> Unit
) : RecyclerView.Adapter<OrdersAdapter.OrderViewHolder>() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeHolders = mutableSetOf<OrderViewHolder>()

    private val tickerRunnable = object : Runnable {
        override fun run() {
            val nowMillis = System.currentTimeMillis()
            activeHolders.forEach { holder ->
                val boundOrder = holder.currentOrder
                if (boundOrder != null && !isCompletedOrCancelled(boundOrder.status)) {
                    holder.tvOrderTiming.text = formatElapsedSinceArrival(boundOrder, nowMillis)
                }
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    init {
        mainHandler.post(tickerRunnable)
    }

    fun stopTicker() {
        mainHandler.removeCallbacks(tickerRunnable)
        mainHandler.removeCallbacksAndMessages(null)
    }

    class OrderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvOrderHeader: TextView = itemView.findViewById(R.id.tvOrderHeader)
        val tvOrderStatusBadge: TextView = itemView.findViewById(R.id.tvOrderStatusBadge)
        val tvOrderTiming: TextView = itemView.findViewById(R.id.tvOrderTiming)
        val tvDriverDispatchStatus: TextView = itemView.findViewById(R.id.tvDriverDispatchStatus)
        val tvOrderDetails: TextView = itemView.findViewById(R.id.tvOrderDetails)
        val btnViewOrder: Button = itemView.findViewById(R.id.btnViewOrder)
        val btnWhatsApp: Button = itemView.findViewById(R.id.btnWhatsApp)
        val btnMap: Button = itemView.findViewById(R.id.btnMap)
        val btnConfirm: Button = itemView.findViewById(R.id.btnConfirm)
        val btnReady: Button = itemView.findViewById(R.id.btnReady)
        val btnCancel: Button = itemView.findViewById(R.id.btnCancel)
        val btnTrackDriver: Button = itemView.findViewById(R.id.btnTrackDriver)
        val btnPrint: Button = itemView.findViewById(R.id.btnPrint)
        var currentOrder: OrderItem? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): OrderViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_order, parent, false)
        return OrderViewHolder(view)
    }

    override fun onViewAttachedToWindow(holder: OrderViewHolder) {
        super.onViewAttachedToWindow(holder)
        activeHolders.add(holder)
    }

    override fun onViewDetachedFromWindow(holder: OrderViewHolder) {
        super.onViewDetachedFromWindow(holder)
        activeHolders.remove(holder)
    }

    private fun resolveMapsUrl(order: OrderItem): String {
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
        if (order.driverLat.isNotBlank() && order.driverLng.isNotBlank()) {
            return "https://www.google.com/maps/search/?api=1&query=${order.driverLat.trim()},${order.driverLng.trim()}"
        }
        return ""
    }

    private fun openLocationLink(context: Context, mapsUrl: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(mapsUrl))
            context.startActivity(intent)
        } catch (t: Throwable) {
            Toast.makeText(context, "تعذر فتح رابط الموقع: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun extractSummaryLines(order: OrderItem): String {
        var addressLine = ""
        var itemsAccountLine = ""

        val addressPrefixes = listOf("العنوان", "عنوان", "المنطقة", "منطقة", "الشارع", "شارع")
        val itemsAccountPrefixes = listOf("حساب الطلبات", "مجموع الأصناف", "مجموع الاصناف", "المجموع الفرعي")

        for (rawLine in order.details.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            if (addressLine.isBlank()) {
                val matchedAddr = addressPrefixes.any { prefix ->
                    line.startsWith("$prefix:") || line.startsWith("$prefix :") || line.startsWith("$prefix：")
                }
                if (matchedAddr) {
                    val value = line.substringAfter(":", "").substringAfter("：", "").trim()
                    addressLine = if (value.isNotBlank()) "العنوان: $value" else line
                    continue
                }
            }

            if (itemsAccountLine.isBlank()) {
                val matchedAccount = itemsAccountPrefixes.any { prefix ->
                    line.startsWith("$prefix:") || line.startsWith("$prefix :") || line.startsWith("$prefix：")
                }
                if (matchedAccount) {
                    val value = line.substringAfter(":", "").substringAfter("：", "").trim()
                    itemsAccountLine = if (value.isNotBlank()) "حساب الطلبات: $value" else line
                    continue
                }
            }
        }

        return buildString {
            if (order.phone.isNotBlank()) {
                append("الهاتف: ${order.phone}\n")
            }
            if (addressLine.isNotBlank()) {
                append("$addressLine\n")
            }
            if (itemsAccountLine.isNotBlank()) {
                append("$itemsAccountLine\n")
            } else if (order.total.isNotBlank()) {
                append("حساب الطلبات: ${order.total}\n")
            }
        }.trim()
    }

    override fun onBindViewHolder(holder: OrderViewHolder, position: Int) {
        val order = orders[position]
        holder.currentOrder = order
        val normalizedStatus = order.status.lowercase().trim()
        val mapsUrl = resolveMapsUrl(order)
        val driverTrackUrl = resolveDriverTrackUrl(order)

        holder.tvOrderHeader.textSize = 18.5f
        holder.tvOrderHeader.text = "طلب #${order.displayNumber} - ${order.customerName}"

        val statusInfo = when (normalizedStatus) {
            "accepted", "confirmed", "preparing" -> Triple(
                "تم الاستلام وجاري التحضير",
                Color.parseColor("#1E3A8A"),
                Color.parseColor("#DBEAFE")
            )
            "ready", "handed_to_driver" -> Triple(
                "تم تسليم للمندوب",
                Color.parseColor("#0369A1"),
                Color.parseColor("#E0F2FE")
            )
            "completed", "done" -> Triple(
                "مكتمل",
                Color.parseColor("#166534"),
                Color.parseColor("#DCFCE7")
            )
            "cancelled", "canceled", "rejected", "refused" -> Triple(
                "تم الرفض",
                Color.parseColor("#991B1B"),
                Color.parseColor("#FEE2E2")
            )
            else -> Triple(
                "بانتظار الموافقة",
                Color.parseColor("#9A3412"),
                Color.parseColor("#FFEDD5")
            )
        }

        holder.tvOrderStatusBadge.textSize = 14.5f
        holder.tvOrderStatusBadge.text = statusInfo.first
        holder.tvOrderStatusBadge.setTextColor(statusInfo.second)
        holder.tvOrderStatusBadge.setBackgroundColor(statusInfo.third)
        holder.tvOrderStatusBadge.setPadding(16, 6, 16, 6)

        val dispatchStatusText = when {
            order.driverName.isNotBlank() || order.dispatchStatus.lowercase().trim() in setOf("accepted", "picked_up", "delivered") -> {
                val dName = if (order.driverName.isNotBlank()) order.driverName else "سائق"
                "تم تعيين سائق: $dName"
            }
            order.dispatchStatus.equals("searching", ignoreCase = true) ||
                normalizedStatus in setOf("accepted", "confirmed", "preparing") -> {
                if (order.isInsulated == 1) "جاري البحث عن سائق (توصيل معزول)" else "جاري البحث عن سائق"
            }
            else -> ""
        }

        if (dispatchStatusText.isNotBlank()) {
            holder.tvDriverDispatchStatus.visibility = View.VISIBLE
            holder.tvDriverDispatchStatus.text = dispatchStatusText
        } else {
            holder.tvDriverDispatchStatus.visibility = View.GONE
            holder.tvDriverDispatchStatus.text = ""
        }

        holder.tvOrderTiming.textSize = 14.5f
        if (isCompleted(normalizedStatus)) {
            holder.tvOrderTiming.text = formatPreparationDuration(order)
            holder.tvOrderTiming.setTextColor(Color.parseColor("#166534"))
        } else if (isCancelled(normalizedStatus)) {
            holder.tvOrderTiming.text = formatElapsedSinceArrival(order, System.currentTimeMillis())
            holder.tvOrderTiming.setTextColor(Color.parseColor("#991B1B"))
        } else {
            holder.tvOrderTiming.text = formatElapsedSinceArrival(order, System.currentTimeMillis())
            holder.tvOrderTiming.setTextColor(Color.parseColor("#7F3E98"))
        }

        holder.tvOrderDetails.textSize = 16.5f
        holder.tvOrderDetails.setLineSpacing(8f, 1.2f)
        holder.tvOrderDetails.text = extractSummaryLines(order)

        holder.btnViewOrder.setOnClickListener {
            onViewClick(order)
        }
        if (mapsUrl.isNotBlank()) {
            holder.btnViewOrder.setOnLongClickListener {
                openLocationLink(holder.itemView.context, mapsUrl)
                true
            }
        } else {
            holder.btnViewOrder.setOnLongClickListener(null)
        }

        if (order.phone.isNotBlank()) {
            holder.btnWhatsApp.visibility = View.VISIBLE
            holder.btnWhatsApp.setOnClickListener { onWhatsAppClick(order) }
        } else {
            holder.btnWhatsApp.visibility = View.GONE
        }

        if (mapsUrl.isNotBlank()) {
            holder.btnMap.visibility = View.VISIBLE
            holder.btnMap.setOnClickListener { openLocationLink(holder.itemView.context, mapsUrl) }
        } else {
            holder.btnMap.visibility = View.GONE
        }

        if (driverTrackUrl.isNotBlank()) {
            holder.btnTrackDriver.visibility = View.VISIBLE
            holder.btnTrackDriver.setOnClickListener {
                openLocationLink(holder.itemView.context, driverTrackUrl)
            }
        } else {
            holder.btnTrackDriver.visibility = View.GONE
            holder.btnTrackDriver.setOnClickListener(null)
        }

        when (normalizedStatus) {
            "accepted", "confirmed", "preparing" -> {
                holder.btnConfirm.visibility = View.GONE
                holder.btnCancel.visibility = View.GONE
                holder.btnReady.visibility = View.VISIBLE
                holder.btnPrint.visibility = View.VISIBLE
            }
            "ready", "handed_to_driver", "completed", "done" -> {
                holder.btnConfirm.visibility = View.GONE
                holder.btnCancel.visibility = View.GONE
                holder.btnReady.visibility = View.GONE
                holder.btnPrint.visibility = View.VISIBLE
            }
            "cancelled", "canceled", "rejected", "refused" -> {
                holder.btnConfirm.visibility = View.GONE
                holder.btnCancel.visibility = View.GONE
                holder.btnReady.visibility = View.GONE
                holder.btnPrint.visibility = View.GONE
            }
            else -> {
                holder.btnConfirm.visibility = View.VISIBLE
                holder.btnCancel.visibility = View.VISIBLE
                holder.btnReady.visibility = View.GONE
                holder.btnPrint.visibility = View.GONE
            }
        }

        holder.btnConfirm.setOnClickListener { onConfirmClick(order) }
        holder.btnReady.setOnClickListener { onReadyClick(order) }
        holder.btnCancel.setOnClickListener { onCancelClick(order) }
        holder.btnPrint.setOnClickListener { onPrintClick(order) }
    }

    override fun getItemCount(): Int = orders.size

    private fun isCompleted(status: String): Boolean {
        return status in setOf("completed", "done", "delivered", "ready", "handed_to_driver")
    }

    private fun isCancelled(status: String): Boolean {
        return status in setOf("cancelled", "canceled", "rejected", "refused")
    }

    private fun isCompletedOrCancelled(status: String): Boolean {
        val s = status.lowercase().trim()
        return isCompleted(s) || isCancelled(s)
    }

    private fun formatElapsedSinceArrival(order: OrderItem, nowMillis: Long): String {
        val createdMillis = parseOrderTimestamp(order.orderDateTime, nowMillis)
            ?: return if (order.orderDateTime.isNotBlank()) order.orderDateTime else "منذ قليل"

        val diffSeconds = max(0L, (nowMillis - createdMillis) / 1000L)
        return "منذ ${formatDurationArabic(diffSeconds)}"
    }

    private fun formatPreparationDuration(order: OrderItem): String {
        val nowMillis = System.currentTimeMillis()
        val startMillis = parseOrderTimestamp(order.acceptedAt, nowMillis)
            ?: parseOrderTimestamp(order.orderDateTime, nowMillis)

        val endMillis = parseOrderTimestamp(order.completedAt, nowMillis)

        if (startMillis != null && endMillis != null && endMillis >= startMillis) {
            val seconds = max(0L, (endMillis - startMillis) / 1000L)
            return "وقت التحضير: ${formatDurationArabic(seconds)}"
        }

        return if (order.orderDateTime.isNotBlank()) "وقت الطلب: ${order.orderDateTime}" else "مكتمل"
    }

    private fun formatDurationArabic(totalSeconds: Long): String {
        val days = totalSeconds / 86400L
        val hours = (totalSeconds % 86400L) / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L

        return when {
            days > 0L -> String.format(Locale.US, "%d ي و %02d س و %02d د", days, hours, minutes)
            hours > 0L -> String.format(Locale.US, "%d س و %02d د و %02d ث", hours, minutes, seconds)
            minutes > 0L -> String.format(Locale.US, "%d د و %02d ث", minutes, seconds)
            else -> "${seconds} ث"
        }
    }

    private fun parseOrderTimestamp(raw: String, referenceNowMillis: Long = System.currentTimeMillis()): Long? {
        val cleaned = raw
            .replace("ص", "AM", ignoreCase = true)
            .replace("م", "PM", ignoreCase = true)
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty()) return null

        cleaned.toLongOrNull()?.let { numeric ->
            return if (numeric < 10_000_000_000L) numeric * 1000L else numeric
        }

        val patterns = listOf(
            "a HH:mm - yyyy/MM/dd",
            "a HH:mm:ss - yyyy/MM/dd",
            "a h:mm - yyyy/MM/dd",
            "a h:mm:ss - yyyy/MM/dd",
            "yyyy-MM-dd HH:mm:ss",
            "dd-MM-yyyy HH:mm:ss",
            "HH:mm:ss dd-MM-yyyy",
            "yyyy/MM/dd HH:mm:ss",
            "dd/MM/yyyy HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm:ss",
            "dd-MM-yyyy hh:mm:ss a",
            "yyyy-MM-dd hh:mm:ss a",
            "hh:mm:ss a dd-MM-yyyy"
        )

        val candidates = mutableListOf<Long>()
        for (pattern in patterns) {
            for (tzId in listOf("Asia/Baghdad", "UTC", TimeZone.getDefault().id)) {
                try {
                    val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                        timeZone = TimeZone.getTimeZone(tzId)
                    }
                    val parsed: Date? = sdf.parse(cleaned)
                    if (parsed != null) {
                        candidates.add(parsed.time)
                    }
                } catch (_: Exception) {
                }
            }
        }

        if (candidates.isEmpty()) return null

        val validPast = candidates.filter { it <= referenceNowMillis + 60_000L }
        return if (validPast.isNotEmpty()) {
            validPast.minByOrNull { abs(referenceNowMillis - it) }
        } else {
            candidates.minByOrNull { abs(referenceNowMillis - it) }
        }
    }
}
