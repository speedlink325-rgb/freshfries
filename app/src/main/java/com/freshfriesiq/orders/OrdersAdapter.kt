package com.freshfriesiq.orders

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class OrdersAdapter(
    private val orders: List<OrderItem>,
    private val onViewClick: (OrderItem) -> Unit,
    private val onWhatsAppClick: (OrderItem) -> Unit,
    private val onConfirmClick: (OrderItem) -> Unit,
    private val onReadyClick: (OrderItem) -> Unit,
    private val onCancelClick: (OrderItem) -> Unit,
    private val onPrintClick: (OrderItem) -> Unit
) : RecyclerView.Adapter<OrdersAdapter.OrderViewHolder>() {

    class OrderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvOrderHeader: TextView = itemView.findViewById(R.id.tvOrderHeader)
        val tvOrderStatusBadge: TextView = itemView.findViewById(R.id.tvOrderStatusBadge)
        val tvOrderDetails: TextView = itemView.findViewById(R.id.tvOrderDetails)
        val btnViewOrder: Button = itemView.findViewById(R.id.btnViewOrder)
        val btnWhatsApp: Button = itemView.findViewById(R.id.btnWhatsApp)
        val btnConfirm: Button = itemView.findViewById(R.id.btnConfirm)
        val btnReady: Button = itemView.findViewById(R.id.btnReady)
        val btnCancel: Button = itemView.findViewById(R.id.btnCancel)
        val btnPrint: Button = itemView.findViewById(R.id.btnPrint)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): OrderViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_order, parent, false)
        return OrderViewHolder(view)
    }

    override fun onBindViewHolder(holder: OrderViewHolder, position: Int) {
        val order = orders[position]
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

        val detailsText = buildString {
            if (order.orderDateTime.isNotBlank()) append("الوقت والتاريخ: ${order.orderDateTime}\n")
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
}
