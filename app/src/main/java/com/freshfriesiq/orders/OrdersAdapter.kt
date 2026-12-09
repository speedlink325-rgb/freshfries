package com.freshfriesiq.orders

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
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

    class OrderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvOrderHeader: TextView = itemView.findViewById(R.id.tvOrderHeader)
        val tvOrderStatusBadge: TextView = itemView.findViewById(R.id.tvOrderStatusBadge)
        val tvOrderTiming: TextView = itemView.findViewById(R.id.tvOrderTiming)
        val tvOrderDetails: TextView = itemView.findViewById(R.id.tvOrderDetails)
        val btnViewOrder: Button = itemView.findViewById(R.id.btnViewOrder)
        val btnWhatsApp: Button = itemView.findViewById(R.id.btnWhatsApp)
        val btnConfirm: Button = itemView.findViewById(R.id.btnConfirm)
        val btnReady: Button = itemView.findViewById(R.id.btnReady)
        val btnCancel: Button = itemView.findViewById(R.id.btnCancel)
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

    override fun onBindViewHolder(holder: OrderViewHolder, position: Int) {
        val order = orders[position]
        holder.currentOrder = order
        val normalizedStatus = order.status.lowercase().trim()

        holder.tvOrderHeader.text = "طلب #${order.displayNumber} -${order.customerName}"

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

        holder.tvOrderStatusBadge.text = statusInfo.first
        holder.tvOrderStatusBadge.setTextColor(statusInfo.second)
        holder.tvOrderStatusBadge.setBackgroundColor(statusInfo.third)
        holder.tvOrderStatusBadge.setPadding(16, 6, 16, 6)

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

        val detailsText = buildString {
            if (order.phone.isNotBlank()) append("الهاتف: ${order.phone}\n")
            if (order.total.isNotBlank()) append("الإجمالي: ${order.total}\n")
            if (order.details.isNotBlank()) append(order.details)
        }.trim()
        holder.tvOrderDetails.text = detailsText

        holder.btnViewOrder.setOnClickListener { onViewClick(order) }

        if (order.phone.isNotBlank()) {
            holder.btnWhatsApp.visibility = View.VISIBLE
            holder.btnWhatsApp.setOnClickListener { onWhatsAppClick(order) }
        } else {
            holder.btnWhatsApp.visibility = View.GONE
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

    private fun formatElapsedSinceArrival(order: OrderItem, nowMillis: Long): String {package com.freshfriesiq.orders

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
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

    class OrderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvOrderHeader: TextView = itemView.findViewById(R.id.tvOrderHeader)
        val tvOrderStatusBadge: TextView = itemView.findViewById(R.id.tvOrderStatusBadge)
        val tvOrderTiming: TextView = itemView.findViewById(R.id.tvOrderTiming)
        val tvOrderDetails: TextView = itemView.findViewById(R.id.tvOrderDetails)
        val btnViewOrder: Button = itemView.findViewById(R.id.btnViewOrder)
        val btnWhatsApp: Button = itemView.findViewById(R.id.btnWhatsApp)
        val btnConfirm: Button = itemView.findViewById(R.id.btnConfirm)
        val btnReady: Button = itemView.findViewById(R.id.btnReady)
        val btnCancel: Button = itemView.findViewById(R.id.btnCancel)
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

    override fun onBindViewHolder(holder: OrderViewHolder, position: Int) {
        val order = orders[position]
        holder.currentOrder = order
        val normalizedStatus = order.status.lowercase().trim()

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

        holder.tvOrderStatusBadge.text = statusInfo.first
        holder.tvOrderStatusBadge.setTextColor(statusInfo.second)
        holder.tvOrderStatusBadge.setBackgroundColor(statusInfo.third)
        holder.tvOrderStatusBadge.setPadding(16, 6, 16, 6)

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

        val detailsText = buildString {
            if (order.phone.isNotBlank()) append("الهاتف: ${order.phone}\n")
            if (order.total.isNotBlank()) append("الإجمالي: ${order.total}\n")
            if (order.details.isNotBlank()) append(order.details)
        }.trim()
        holder.tvOrderDetails.text = detailsText

        holder.btnViewOrder.setOnClickListener { onViewClick(order) }

        if (order.phone.isNotBlank()) {
            holder.btnWhatsApp.visibility = View.VISIBLE
            holder.btnWhatsApp.setOnClickListener { onWhatsAppClick(order) }
        } else {
            holder.btnWhatsApp.visibility = View.GONE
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
        return status in setOf("completed", "done")
    }

    private fun isCancelled(status: String): Boolean {
        return status in setOf("cancelled", "canceled", "rejected", "refused")
    }

    private fun isCompletedOrCancelled(status: String): Boolean {
        val s = status.lowercase().trim()
        return isCompleted(s) || isCancelled(s)
    }

    private fun formatElapsedSinceArrival(order: OrderItem, nowMillis: Long): String {
        val createdMillis = parseOrderTimestamp(order.orderDateTime)
            ?: return if (order.orderDateTime.isNotBlank()) order.orderDateTime else "منذ قليل"

        val diffSeconds = max(0L, (nowMillis - createdMillis) / 1000L)
        return "منذ ${formatDurationArabic(diffSeconds)}"
    }

    private fun formatPreparationDuration(order: OrderItem): String {
        val startMillis = readOptionalTimestampMillis(order, listOf("acceptedAt", "accepted_at", "preparingAt", "preparing_at"))
            ?: parseOrderTimestamp(order.orderDateTime)

        val endMillis = readOptionalTimestampMillis(order, listOf("completedAt", "completed_at", "updatedAt", "updated_at", "deliveredAt", "delivered_at"))

        if (startMillis != null && endMillis != null && endMillis >= startMillis) {
            val seconds = max(0L, (endMillis - startMillis) / 1000L)
            return "وقت التحضير: ${formatDurationArabic(seconds)}"
        }

        val fallbackText = readOptionalString(order, listOf("prepDuration", "preparationTime", "durationText"))
        if (!fallbackText.isNullOrBlank()) {
            return "وقت التحضير: $fallbackText"
        }

        return if (order.orderDateTime.isNotBlank()) "وقت الطلب: ${order.orderDateTime}" else "مكتمل"
    }

    private fun formatDurationArabic(totalSeconds: Long): String {
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L

        return when {
            hours > 0L -> String.format(Locale.US, "%d س و %02d د و %02d ث", hours, minutes, seconds)
            minutes > 0L -> String.format(Locale.US, "%d د و %02d ث", minutes, seconds)
            else -> "${seconds} ث"
        }
    }

    private fun parseOrderTimestamp(raw: String): Long? {
        val value = raw.trim()
        if (value.isEmpty()) return null

        value.toLongOrNull()?.let { numeric ->
            return if (numeric < 10_000_000_000L) numeric * 1000L else numeric
        }

        val patterns = listOf(
            "yyyy-MM-dd HH:mm:ss",
            "dd-MM-yyyy HH:mm:ss",
            "HH:mm:ss dd-MM-yyyy",
            "yyyy/MM/dd HH:mm:ss",
            "dd/MM/yyyy HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm:ss"
        )

        for (pattern in patterns) {
            for (tzId in listOf("Asia/Baghdad", TimeZone.getDefault().id)) {
                try {
                    val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                        timeZone = TimeZone.getTimeZone(tzId)
                    }
                    val parsed: Date? = sdf.parse(value)
                    if (parsed != null) {
                        return parsed.time
                    }
                } catch (_: Exception) {
                }
            }
        }
        return null
    }

    private fun readOptionalTimestampMillis(order: OrderItem, fieldNames: List<String>): Long? {
        val raw = readOptionalString(order, fieldNames) ?: return null
        return parseOrderTimestamp(raw)
    }

    private fun readOptionalString(order: OrderItem, fieldNames: List<String>): String? {
        for (name in fieldNames) {
            try {
                val field = order.javaClass.getDeclaredField(name)
                field.isAccessible = true
                val value = field.get(order)?.toString()?.trim()
                if (!value.isNullOrEmpty()) return value
            } catch (_: Exception) {
            }
            try {
                val getterName = "get" + name.replaceFirstChar { it.uppercaseChar() }
                val method = order.javaClass.getMethod(getterName)
                val value = method.invoke(order)?.toString()?.trim()
                if (!value.isNullOrEmpty()) return value
            } catch (_: Exception) {
            }
        }
        return null
    }
}
