package com.freshfriesiq.orders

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
    private val onCancelClick: (OrderItem) -> Unit
) : RecyclerView.Adapter<OrdersAdapter.OrderViewHolder>() {

    class OrderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvOrderHeader: TextView = itemView.findViewById(R.id.tvOrderHeader)
        val tvOrderDetails: TextView = itemView.findViewById(R.id.tvOrderDetails)
        val btnViewOrder: Button = itemView.findViewById(R.id.btnViewOrder)
        val btnConfirm: Button = itemView.findViewById(R.id.btnConfirm)
        val btnCancel: Button = itemView.findViewById(R.id.btnCancel)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): OrderViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_order, parent, false)
        return OrderViewHolder(view)
    }

    override fun onBindViewHolder(holder: OrderViewHolder, position: Int) {
        val order = orders[position]

        holder.tvOrderHeader.text = "طلب #${order.id} - ${order.customerName}"

        val summaryText = buildString {
            if (order.phone.isNotBlank()) append("الهاتف: ${order.phone}\n")
            if (order.total.isNotBlank()) append("الإجمالي: ${order.total}\n")
            if (order.details.isNotBlank()) append("التفاصيل: ${order.details}")
        }.trim()

        holder.tvOrderDetails.text = summaryText

        holder.btnViewOrder.setOnClickListener {
            onViewClick(order)
        }

        holder.btnConfirm.setOnClickListener {
            onConfirmClick(order)
        }

        holder.btnCancel.setOnClickListener {
            onCancelClick(order)
        }
    }

    override fun getItemCount(): Int = orders.size
}
