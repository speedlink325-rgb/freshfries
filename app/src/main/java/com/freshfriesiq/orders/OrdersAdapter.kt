package com.freshfriesiq.orders

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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
        val tvOrderHeader: TextView? = itemView.findViewById(R.id.tvOrderHeader)
        val tvOrderStatusBadge: TextView? = itemView.findViewById(R.id.tvOrderStatusBadge)
        val tvOrderDetails: TextView? = itemView.findViewById(R.id.tvOrderDetails)
        val btnViewOrder: View? = itemView.findViewById(R.id.btnViewOrder)
        val btnConfirm: View? = itemView.findViewById(R.id.btnConfirm)
        val btnReady: View? = itemView.findViewById(R.id.btnReady)
        val btnCancel: View? = itemView.findViewById(R.id.btnCancel)
        val btnPrint: View? = itemView.findViewById(R.id.btnPrint)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): OrderViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_order, parent, false)
        return OrderViewHolder(view)
    }

    override fun onBindViewHolder(holder: OrderViewHolder, position: Int) {
        if (position !in orders.indices) return
        val order = orders[position]
        val statusLower = order.status.lowercase().trim()

        holder.tvOrderHeader?.text = "طلب #${order.id} - ${order.customerName}"

        val summaryText = buildString {
            if (order.phone.isNotBlank()) append("الهاتف: ${order.phone}\n")
            if (order.total.isNotBlank()) append("الإجمالي: ${order.total}\n")
            if (order.details.isNotBlank()) append("التفاصيل:\n${order.details}")
        }.trim()

        holder.tvOrderDetails?.text = summaryText

        when (statusLower) {
            "accepted", "confirmed", "preparing" -> {
                holder.tvOrderStatusBadge?.text = "الحالة: مقبول / قيد التجهيز"
                holder.btnConfirm?.visibility = View.GONE
                holder.btnReady?.visibility = View.VISIBLE
                holder.btnCancel?.visibility = View.VISIBLE
                holder.btnPrint?.visibility = View.GONE
            }
            "ready", "completed", "done" -> {
                holder.tvOrderStatusBadge?.text = "الحالة: جاهز للتسليم"
                holder.btnConfirm?.visibility = View.GONE
                holder.btnReady?.visibility = View.GONE
                holder.btnCancel?.visibility = View.GONE
                holder.btnPrint?.visibility = View.VISIBLE
            }
            else -> {
                holder.tvOrderStatusBadge?.text = "الحالة: معلق (بانتظار الموافقة)"
                holder.btnConfirm?.visibility = View.VISIBLE
                holder.btnReady?.visibility = View.GONE
                holder.btnCancel?.visibility = View.VISIBLE
                holder.btnPrint?.visibility = View.GONE
            }
        }

        holder.btnViewOrder?.setOnClickListener { onViewClick(order) }
        holder.btnConfirm?.setOnClickListener { onConfirmClick(order) }
        holder.btnReady?.setOnClickListener { onReadyClick(order) }
        holder.btnCancel?.setOnClickListener { onCancelClick(order) }
        holder.btnPrint?.setOnClickListener { onPrintClick(order) }
    }

    override fun getItemCount(): Int = orders.size
}
