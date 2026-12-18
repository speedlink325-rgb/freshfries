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
import kotlin.math.max

class OrdersAdapter(
    private val orders: List<OrderItem>,
    private val onViewClick: (OrderItem) -> Unit,
    private val onWhatsAppClick: (OrderItem) -> Unit,
    private val onConfirmClick: (OrderItem) -> Unit,
    private val onReadyClick: (OrderItem) -> Unit,
    private val onCompleteClick: (OrderItem) -> Unit,
    private val onCancelClick: (OrderItem) -> Unit,
    private val onAssignDriverClick: (OrderItem) -> Unit,
    private val onPrintClick: (OrderItem) -> Unit
) : RecyclerView.Adapter<OrdersAdapter.OrderViewHolder>() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeHolders = mutableSetOf<OrderViewHolder>()

    private val tickerRunnable = object : Runnable {
        override fun run() {
            val nowMillis = System.currentTimeMillis()
            activeHolders.forEach { holder ->
                val boundOrder = holder.currentOrder
                if (
                    boundOrder != null &&
                    !isOrderCompleted(boundOrder) &&
                    !OrderStatusHelper.isTerminal(boundOrder.status)
                ) {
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
        val btnComplete: Button = itemView.findViewById(R.id.btnComplete)
        val btnCancel: Button = itemView.findViewById(R.id.btnCancel)
        val btnAssignDriver: Button = itemView.findViewById(R.id.btnAssignDriver)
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

    override fun onViewRecycled(holder: OrderViewHolder) {
        super.onViewRecycled(holder)
        activeHolders.remove(holder)
        holder.currentOrder = null
    }

    private fun isOrderCompleted(order: OrderItem): Boolean {
        val isReservation = OrderStatusHelper.isReservation(order)
        val normalizedStatus = OrderStatusHelper.normalize(order.status)
        val normalizedDispatch = OrderStatusHelper.normalize(order.dispatchStatus)
        return OrderStatusHelper.isCompleted(normalizedStatus) ||
            (!isReservation && normalizedDispatch == "delivered") ||
            order.completedAt.isNotBlank()
    }

    private fun resolveMapsUrl(order: OrderItem): String {
        if (OrderStatusHelper.isReservation(order)) return ""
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

    private fun isPickedUpState(order: OrderItem): Boolean {
        if (OrderStatusHelper.isReservation(order) || isOrderCompleted(order)) return false
        val disp = OrderStatusHelper.normalize(order.dispatchStatus)
        val st = OrderStatusHelper.normalize(order.status)
        return OrderStatusHelper.isPickedUpOrDelivery(st) ||
            disp in setOf("picked_up", "handed_to_driver", "out_for_delivery", "on_the_way")
    }

    private fun isDriverAccepted(order: OrderItem): Boolean {
        if (OrderStatusHelper.isReservation(order)) return false
        val disp = OrderStatusHelper.normalize(order.dispatchStatus)
        val st = OrderStatusHelper.normalize(order.status)
        return disp in setOf("accepted", "picked_up", "delivered", "on_the_way") ||
            OrderStatusHelper.isPickedUpOrDelivery(st) ||
            OrderStatusHelper.isCompleted(st) ||
            (order.driverName.isNotBlank() && disp != "offered" && disp != "searching")
    }

    private fun resolveDriverTrackUrl(order: OrderItem): String {
        if (OrderStatusHelper.isReservation(order) || isOrderCompleted(order) || !isDriverAccepted(order)) return ""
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

    private fun openLocationLink(context: Context, mapsUrl: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(mapsUrl))
            context.startActivity(intent)
        } catch (t: Throwable) {
            Toast.makeText(context, "تعذر فتح رابط الموقع: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun isPlaceholderNote(text: String): Boolean {
        val t = text.trim().lowercase(Locale.ROOT)
        return t.isEmpty() ||
            t == "ملاحظات إضافية حول الطلب أو الحجز" ||
            t == "ملاحظات اضافية حول الطلب او الحجز" ||
            t == "لا يوجد" ||
            t == "لا توجد" ||
            t == "-"
    }

    private fun extractSummaryLines(order: OrderItem): String {
        val isReservation = OrderStatusHelper.isReservation(order)
        var addressLine = ""
        var noteLine = order.customerNotes.trim()
        val addressPrefixes = listOf(
            "العنوان التفصيلي", "العنوان", "عنوان", "المنطقة", "منطقة", "الشارع", "شارع",
            "أقرب شارع", "اقرب شارع", "أقرب نقطة دالة", "اقرب نقطة دالة", "نقطة دالة"
        )

        for (rawLine in order.details.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (addressLine.isBlank()) {
                val matchedAddr = addressPrefixes.any { prefix ->
                    line.startsWith("$prefix:") || line.startsWith("$prefix :") || line.startsWith("$prefix：") || line.contains(prefix)
                }
                if (matchedAddr) {
                    val value = line.substringAfter(":", "").substringAfter("：", "").trim()
                    addressLine = if (value.isNotBlank()) "العنوان التفصيلي: $value" else line
                }
            }
            if (isPlaceholderNote(noteLine)) {
                val lower = line.lowercase(Locale.ROOT)
                if (
                    lower.startsWith("ملاحظات إضافية") || lower.startsWith("ملاحظات اضافية") ||
                    lower.startsWith("ملاحظات:") || lower.startsWith("ملاحظات :") ||
                    lower.startsWith("ملاحظة:") || lower.startsWith("ملاحظة :")
                ) {
                    val valNote = line.substringAfter(":", "").substringAfter("：", "").trim()
                    if (!isPlaceholderNote(valNote)) noteLine = valNote
                }
            }
        }

        val billing = OrderBillingHelper.computeBilling(order)

        return buildString {
            if (isReservation) append("نوع الطلب: حجز\n")
            if (order.phone.isNotBlank()) append("الهاتف: ${order.phone}\n")
            if (!isReservation && addressLine.isNotBlank()) append("$addressLine\n")
            if (!isPlaceholderNote(noteLine)) append("ملاحظات إضافية: $noteLine\n")
            append("حساب الطلبات: ${OrderBillingHelper.formatIqd(billing.itemsSubtotal)}\n")
            if (billing.discountAmount > 0L) append("الخصم: -${OrderBillingHelper.formatIqd(billing.discountAmount)}\n")
            if (!isReservation && billing.deliveryFee > 0L) append("أجرة التوصيل: ${OrderBillingHelper.formatIqd(billing.deliveryFee)}\n")
            append("المجموع النهائي: ${OrderBillingHelper.formatIqd(billing.finalTotal)}")
        }.trim()
    }

    override fun onBindViewHolder(holder: OrderViewHolder, position: Int) {
        val order = orders[position]
        holder.currentOrder = order
        val isReservation = OrderStatusHelper.isReservation(order)
        val completedOrder = isOrderCompleted(order)
        val normalizedStatus = if (completedOrder) "delivered" else OrderStatusHelper.normalize(order.status)
        val normalizedDispatch = if (completedOrder) "delivered" else OrderStatusHelper.normalize(order.dispatchStatus)
        val mapsUrl = if (isReservation) "" else resolveMapsUrl(order)
        val driverTrackUrl = if (isReservation) "" else resolveDriverTrackUrl(order)
        val isPickedUpStatus = !isReservation && !completedOrder && isPickedUpState(order)

        holder.tvOrderHeader.textSize = 18.5f
        holder.tvOrderHeader.text = if (isReservation) {
            "طلب #${order.displayNumber} — حجز - ${order.customerName}"
        } else {
            "طلب #${order.displayNumber} - ${order.customerName}"
        }

        val statusInfo = when {
            completedOrder -> Triple(
                "مكتمل",
                Color.parseColor("#166534"),
                Color.parseColor("#DCFCE7")
            )
            isPickedUpStatus -> Triple(
                "تم الاستلام وفي طريقه للزبون",
                Color.parseColor("#0369A1"),
                Color.parseColor("#E0F2FE")
            )
            normalizedStatus == "ready" -> Triple(
                if (isReservation) "الحجز جاهز بانتظار استلامك" else "انتظار استلام السائق طلبك",
                Color.parseColor("#7A4F01"),
                Color.parseColor("#FEF3C7")
            )
            OrderStatusHelper.isPreparing(normalizedStatus) -> Triple(
                if (isReservation) "تم تأكيد الحجز وجاري التحضير" else "تم قبول طلبك وجاري التحضير",
                Color.parseColor("#1E3A8A"),
                Color.parseColor("#DBEAFE")
            )
            OrderStatusHelper.isCancelled(normalizedStatus) -> Triple(
                "تم الرفض",
                Color.parseColor("#991B1B"),
                Color.parseColor("#FEE2E2")
            )
            else -> Triple(
                if (isReservation) "بانتظار تأكيد الحجز" else "بانتظار الموافقة",
                Color.parseColor("#9A3412"),
                Color.parseColor("#FFEDD5")
            )
        }

        holder.tvOrderStatusBadge.textSize = 14.5f
        holder.tvOrderStatusBadge.text = statusInfo.first
        holder.tvOrderStatusBadge.setTextColor(statusInfo.second)
        holder.tvOrderStatusBadge.setBackgroundColor(statusInfo.third)
        holder.tvOrderStatusBadge.setPadding(16, 6, 16, 6)

        val acceptedDriver = !isReservation && isDriverAccepted(order)
        val isSearchingDriver = !isReservation &&
            !completedOrder &&
            !acceptedDriver &&
            !OrderStatusHelper.isTerminal(normalizedStatus) &&
            !isPickedUpStatus &&
            normalizedDispatch in setOf("searching", "offered")

        if (acceptedDriver) {
            val dName = if (order.driverName.isNotBlank()) order.driverName else "سائق"
            val extra = listOfNotNull(
                order.vehicleType.takeIf { it.isNotBlank() },
                order.driverPhone.takeIf { it.isNotBlank() }
            ).joinToString(" | ")
            holder.tvDriverDispatchStatus.visibility = View.VISIBLE
            holder.tvDriverDispatchStatus.text = if (extra.isNotBlank()) {
                "تم تعيين سائق: $dName ($extra)"
            } else {
                "تم تعيين سائق: $dName"
            }
        } else {
            holder.tvDriverDispatchStatus.visibility = View.GONE
            holder.tvDriverDispatchStatus.text = ""
        }

        holder.btnAssignDriver.text = if (isSearchingDriver) {
            "جاري البحث عن اقرب سائق"
        } else {
            "تعيين سائق"
        }

        holder.btnComplete.text = when {
            isReservation -> "تم تسليم طلب الحجز للزبون"
            acceptedDriver -> "تأكيد استلام المندوب"
            else -> "تم تسليم للمندوب خارجي"
        }

        val nowMs = System.currentTimeMillis()
        holder.tvOrderTiming.textSize = 14.5f
        when {
            completedOrder -> {
                holder.tvOrderTiming.text = formatPreparationDuration(order, nowMs)
                holder.tvOrderTiming.setTextColor(Color.parseColor("#166534"))
            }
            OrderStatusHelper.isCancelled(normalizedStatus) -> {
                holder.tvOrderTiming.text = formatElapsedSinceArrival(order, nowMs)
                holder.tvOrderTiming.setTextColor(Color.parseColor("#991B1B"))
            }
            else -> {
                holder.tvOrderTiming.text = formatElapsedSinceArrival(order, nowMs)
                holder.tvOrderTiming.setTextColor(Color.parseColor("#7F3E98"))
            }
        }

        holder.tvOrderDetails.textSize = 16.5f
        holder.tvOrderDetails.setLineSpacing(8f, 1.2f)
        holder.tvOrderDetails.text = extractSummaryLines(order)

        holder.btnViewOrder.setOnClickListener {
            holder.currentOrder?.let(onViewClick)
        }
        if (!isReservation && mapsUrl.isNotBlank()) {
            holder.btnViewOrder.setOnLongClickListener {
                val cur = holder.currentOrder ?: return@setOnLongClickListener false
                val curUrl = resolveMapsUrl(cur)
                if (curUrl.isNotBlank()) {
                    openLocationLink(holder.itemView.context, curUrl)
                    true
                } else {
                    false
                }
            }
        } else {
            holder.btnViewOrder.setOnLongClickListener(null)
        }

        if (order.phone.isNotBlank()) {
            holder.btnWhatsApp.visibility = View.VISIBLE
            holder.btnWhatsApp.setOnClickListener {
                holder.currentOrder?.let(onWhatsAppClick)
            }
        } else {
            holder.btnWhatsApp.visibility = View.GONE
            holder.btnWhatsApp.setOnClickListener(null)
        }

        if (!isReservation && mapsUrl.isNotBlank()) {
            holder.btnMap.visibility = View.VISIBLE
            holder.btnMap.setOnClickListener {
                holder.currentOrder?.let { cur ->
                    val curUrl = resolveMapsUrl(cur)
                    if (curUrl.isNotBlank()) openLocationLink(holder.itemView.context, curUrl)
                }
            }
        } else {
            holder.btnMap.visibility = View.GONE
            holder.btnMap.setOnClickListener(null)
        }

        if (!isReservation && driverTrackUrl.isNotBlank()) {
            holder.btnTrackDriver.visibility = View.VISIBLE
            holder.btnTrackDriver.setOnClickListener {
                holder.currentOrder?.let { cur ->
                    val curTrackUrl = resolveDriverTrackUrl(cur)
                    if (curTrackUrl.isNotBlank()) openLocationLink(holder.itemView.context, curTrackUrl)
                }
            }
        } else {
            holder.btnTrackDriver.visibility = View.GONE
            holder.btnTrackDriver.setOnClickListener(null)
        }

        val canAssignDriver = !isReservation &&
            !completedOrder &&
            !acceptedDriver &&
            !OrderStatusHelper.isCompleted(normalizedStatus) &&
            !OrderStatusHelper.isCancelled(normalizedStatus) &&
            !isPickedUpStatus &&
            (OrderStatusHelper.isPreparing(normalizedStatus) ||
                normalizedStatus in setOf("pending", "new", "waiting", "ready"))

        when {
            completedOrder -> {
                holder.btnConfirm.visibility = View.GONE
                holder.btnCancel.visibility = View.GONE
                holder.btnReady.visibility = View.GONE
                holder.btnComplete.visibility = View.GONE
                holder.btnAssignDriver.visibility = View.GONE
                holder.btnPrint.visibility = View.VISIBLE
            }
            isPickedUpStatus || normalizedStatus == "ready" -> {
                holder.btnConfirm.visibility = View.GONE
                holder.btnCancel.visibility = View.GONE
                holder.btnReady.visibility = View.GONE
                holder.btnComplete.visibility = View.VISIBLE
                holder.btnAssignDriver.visibility = if (canAssignDriver) View.VISIBLE else View.GONE
                holder.btnPrint.visibility = View.VISIBLE
            }
            OrderStatusHelper.isPreparing(normalizedStatus) -> {
                holder.btnConfirm.visibility = View.GONE
                holder.btnCancel.visibility = View.GONE
                holder.btnReady.visibility = View.VISIBLE
                holder.btnComplete.visibility = View.GONE
                holder.btnAssignDriver.visibility = if (canAssignDriver) View.VISIBLE else View.GONE
                holder.btnPrint.visibility = View.VISIBLE
            }
            OrderStatusHelper.isCancelled(normalizedStatus) -> {
                holder.btnConfirm.visibility = View.GONE
                holder.btnCancel.visibility = View.GONE
                holder.btnReady.visibility = View.GONE
                holder.btnComplete.visibility = View.GONE
                holder.btnAssignDriver.visibility = View.GONE
                holder.btnPrint.visibility = View.GONE
            }
            else -> {
                holder.btnConfirm.visibility = View.VISIBLE
                holder.btnCancel.visibility = View.VISIBLE
                holder.btnReady.visibility = View.GONE
                holder.btnComplete.visibility = View.GONE
                holder.btnAssignDriver.visibility = if (canAssignDriver) View.VISIBLE else View.GONE
                holder.btnPrint.visibility = View.GONE
            }
        }

        holder.btnConfirm.setOnClickListener { holder.currentOrder?.let(onConfirmClick) }
        holder.btnReady.setOnClickListener { holder.currentOrder?.let(onReadyClick) }
        holder.btnComplete.setOnClickListener { holder.currentOrder?.let(onCompleteClick) }
        holder.btnCancel.setOnClickListener { holder.currentOrder?.let(onCancelClick) }
        holder.btnAssignDriver.setOnClickListener { holder.currentOrder?.let(onAssignDriverClick) }
        holder.btnPrint.setOnClickListener { holder.currentOrder?.let(onPrintClick) }
    }

    override fun getItemCount(): Int = orders.size

    private fun formatElapsedSinceArrival(order: OrderItem, nowMillis: Long): String {
        val createdMillis = parseOrderTimestamp(order.orderDateTime, nowMillis)
            ?: return if (order.orderDateTime.isNotBlank()) order.orderDateTime else "منذ قليل"

        val diffSeconds = max(0L, (nowMillis - createdMillis) / 1000L)
        return "منذ ${formatDurationArabic(diffSeconds)}"
    }

    private fun formatPreparationDuration(order: OrderItem, nowMillis: Long): String {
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

        val baghdadTz = TimeZone.getTimeZone("Asia/Baghdad")
        val dateOnlyTz = TimeZone.getTimeZone("UTC")

        val dateTimePatterns = listOf(
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd HH:mm",
            "yyyy/MM/dd HH:mm:ss",
            "yyyy/MM/dd HH:mm",
            "dd-MM-yyyy HH:mm:ss",
            "dd-MM-yyyy HH:mm",
            "dd/MM/yyyy HH:mm:ss",
            "dd/MM/yyyy HH:mm",
            "yyyy-MM-dd hh:mm:ss a",
            "yyyy-MM-dd hh:mm a",
            "dd/MM/yyyy hh:mm:ss a",
            "dd/MM/yyyy hh:mm a",
            "MM/dd/yyyy hh:mm:ss a",
            "MM/dd/yyyy hh:mm a"
        )

        for (pattern in dateTimePatterns) {
            try {
                val parser = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = baghdadTz
                    isLenient = false
                }
                val parsed = parser.parse(cleaned)
                if (parsed != null) return parsed.time
            } catch (_: Throwable) {
            }
        }

        val timeOnlyPatterns = listOf("HH:mm:ss", "HH:mm", "hh:mm:ss a", "hh:mm a")
        for (pattern in timeOnlyPatterns) {
            try {
                val timeParser = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = baghdadTz
                    isLenient = false
                }
                val parsedTime = timeParser.parse(cleaned)
                if (parsedTime != null) {
                    val calNow = java.util.Calendar.getInstance(baghdadTz).apply {
                        timeInMillis = referenceNowMillis
                    }
                    val calTime = java.util.Calendar.getInstance(baghdadTz).apply {
                        time = parsedTime
                    }
                    val candidate = java.util.Calendar.getInstance(baghdadTz).apply {
                        set(java.util.Calendar.YEAR, calNow.get(java.util.Calendar.YEAR))
                        set(java.util.Calendar.MONTH, calNow.get(java.util.Calendar.MONTH))
                        set(java.util.Calendar.DAY_OF_MONTH, calNow.get(java.util.Calendar.DAY_OF_MONTH))
                        set(java.util.Calendar.HOUR_OF_DAY, calTime.get(java.util.Calendar.HOUR_OF_DAY))
                        set(java.util.Calendar.MINUTE, calTime.get(java.util.Calendar.MINUTE))
                        set(java.util.Calendar.SECOND, calTime.get(java.util.Calendar.SECOND))
                        set(java.util.Calendar.MILLISECOND, 0)
                    }
                    var candidateMillis = candidate.timeInMillis
                    if (candidateMillis - referenceNowMillis > 12L * 3600L * 1000L) {
                        candidateMillis -= 24L * 3600L * 1000L
                    }
                    return candidateMillis
                }
            } catch (_: Throwable) {
            }
        }

        val dateOnlyPatterns = listOf("yyyy-MM-dd", "dd-MM-yyyy", "dd/MM/yyyy")
        for (pattern in dateOnlyPatterns) {
            try {
                val parser = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = dateOnlyTz
                    isLenient = false
                }
                val parsed: Date? = parser.parse(cleaned)
                if (parsed != null) return parsed.time
            } catch (_: Throwable) {
            }
        }

        return null
    }
}
