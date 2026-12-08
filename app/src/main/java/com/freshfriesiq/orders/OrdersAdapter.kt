package com.freshfriesiq.orders

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class OrdersAdapter(
    private val orders: List<OrderItem>,
    private val onConfirmClick: (OrderItem) -> Unit,
    private val onCancelClick: (OrderItem) -> Unit
) : RecyclerView.Adapter<OrdersAdapter.OrderViewHolder>() {

    class OrderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvCustomerName: TextView = itemView.findViewById(R.id.tvCustomerName)
        val tvPhone: TextView = itemView.findViewById(R.id.tvPhone)
        val tvTotal: TextView = itemView.findViewById(R.id.tvTotal)
        val tvDetails: TextView = itemView.findViewById(R.id.tvDetails)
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

        holder.tvCustomerName.text = order.customerName
        holder.tvPhone.text = order.phone
        holder.tvTotal.text = order.total
        holder.tvDetails.text = order.details

        holder.btnConfirm.setOnClickListener {
            onConfirmClick(order)
        }

        holder.btnCancel.setOnClickListener {
            onCancelClick(order)
        }
    }

    override fun getItemCount(): Int = orders.size
}
