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

        holder.tvOrderHeader.text = "طلب #${order.id} - ${order.customerName}"

        val detailsText = buildString {
            if (order.phone.isNotBlank()) append("الهاتف: ${order.phone}\n")
            if (order.total.isNotBlank()) append("الإجمالي: ${order.total}\n")
            if (order.details.isNotBlank()) append("التفاصيل:\n${order.details}")
        }.trim()
        holder.tvOrderDetails.text = detailsText

        // لون زر عرض الطلب الافتراضي
        holder.btnViewOrder.setBackgroundColor(Color.parseColor("#3949AB"))
        holder.btnViewOrder.setTextColor(Color.WHITE)
        holder.btnViewOrder.setOnClickListener { onViewClick(order) }

        holder.btnPrint.setOnClickListener { onPrintClick(order) }

        when (normalizedStatus) {
            "accepted", "confirmed", "preparing" -> {
                holder.tvOrderStatusBadge.text = "جاري التحضير"
                holder.tvOrderStatusBadge.setTextColor(Color.parseColor("#EF6C00"))

                // زر الحالة يظهر كـ "جاري التحضير" باللون البرتقالي
                holder.btnConfirm.visibility = View.VISIBLE
                holder.btnConfirm.text = "جاري التحضير"
                holder.btnConfirm.setBackgroundColor(Color.parseColor("#EF6C00"))
                holder.btnConfirm.setTextColor(Color.WHITE)
                holder.btnConfirm.setOnClickListener { onViewClick(order) }

                // زر "مكتمل" باللون الأخضر لإتمام الطلب
                holder.btnReady.visibility = View.VISIBLE
                holder.btnReady.text = "مكتمل"
                holder.btnReady.setBackgroundColor(Color.parseColor("#2E7D32"))
                holder.btnReady.setTextColor(Color.WHITE)
                holder.btnReady.setOnClickListener { onReadyClick(order) }

                // زر "رفض" باللون الأحمر
                holder.btnCancel.visibility = View.VISIBLE
                holder.btnCancel.text = "رفض"
                holder.btnCancel.setBackgroundColor(Color.parseColor("#C62828"))
                holder.btnCancel.setTextColor(Color.WHITE)
                holder.btnCancel.setOnClickListener { onCancelClick(order) }

                holder.btnPrint.visibility = View.GONE
            }

            "ready", "completed", "done" -> {
                holder.tvOrderStatusBadge.text = "مكتمل"
                holder.tvOrderStatusBadge.setTextColor(Color.parseColor("#2E7D32"))

                holder.btnConfirm.visibility = View.GONE
                holder.btnReady.visibility = View.GONE
                holder.btnCancel.visibility = View.GONE

                holder.btnPrint.visibility = View.VISIBLE
                holder.btnPrint.text = "طباعة إيصال حراري (58mm)"
                holder.btnPrint.setBackgroundColor(Color.parseColor("#1565C0"))
                holder.btnPrint.setTextColor(Color.WHITE)
            }

            "cancelled", "canceled", "rejected", "refused" -> {
                holder.tvOrderStatusBadge.text = "مرفوض"
                holder.tvOrderStatusBadge.setTextColor(Color.parseColor("#C62828"))

                holder.btnConfirm.visibility = View.GONE
                holder.btnReady.visibility = View.GONE
                holder.btnCancel.visibility = View.GONE
                holder.btnPrint.visibility = View.GONE
            }

            else -> {
                holder.tvOrderStatusBadge.text = "معلق (بانتظار الموافقة)"
                holder.tvOrderStatusBadge.setTextColor(Color.parseColor("#4A148C"))

                holder.btnConfirm.visibility = View.VISIBLE
                holder.btnConfirm.text = "موافقة"
                holder.btnConfirm.setBackgroundColor(Color.parseColor("#2E7D32"))
                holder.btnConfirm.setTextColor(Color.WHITE)
                holder.btnConfirm.setOnClickListener { onConfirmClick(order) }

                holder.btnCancel.visibility = View.VISIBLE
                holder.btnCancel.text = "رفض"
                holder.btnCancel.setBackgroundColor(Color.parseColor("#C62828"))
                holder.btnCancel.setTextColor(Color.WHITE)
                holder.btnCancel.setOnClickListener { onCancelClick(order) }

                holder.btnReady.visibility = View.GONE
                holder.btnPrint.visibility = View.GONE
            }
        }
    }

    override fun getItemCount(): Int = orders.size
}
