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
        val tvTitle: TextView? = itemView.findViewById(R.id.tvOrderTitle)
        val tvStatus: TextView? = itemView.findViewById(R.id.tvOrderStatus)
        val tvPhone: TextView? = itemView.findViewById(R.id.tvOrderPhone)
        val tvTotal: TextView? = itemView.findViewById(R.id.tvOrderTotal)
        val tvDetails: TextView? = itemView.findViewById(R.id.tvOrderDetails)

        val btnView: Button? = itemView.findViewById(R.id.btnViewOrder)
        val btnConfirm: Button? = itemView.findViewById(R.id.btnConfirmOrder)
        val btnReady: Button? = itemView.findViewById(R.id.btnReadyOrder)
        val btnCancel: Button? = itemView.findViewById(R.id.btnCancelOrder)
        val btnPrint: Button? = itemView.findViewById(R.id.btnPrintOrder)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): OrderViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_order, parent, false)
        return OrderViewHolder(view)
    }

    override fun onBindViewHolder(holder: OrderViewHolder, position: Int) {
        val order = orders[position]
        val normalizedStatus = order.status.lowercase().trim()

        holder.tvTitle?.text = "طلب #${order.id} - ${order.customerName}"

        if (order.phone.isNotBlank()) {
            holder.tvPhone?.visibility = View.VISIBLE
            holder.tvPhone?.text = "الهاتف: ${order.phone}"
        } else {
            holder.tvPhone?.visibility = View.GONE
        }

        holder.tvTotal?.text = "الإجمالي: ${order.total}"

        if (order.details.isNotBlank()) {
            holder.tvDetails?.visibility = View.VISIBLE
            holder.tvDetails?.text = "التفاصيل:\n${order.details}"
        } else {
            holder.tvDetails?.visibility = View.GONE
        }

        holder.btnView?.setOnClickListener { onViewClick(order) }
        holder.btnPrint?.setOnClickListener { onPrintClick(order) }

        when (normalizedStatus) {
            "accepted", "confirmed", "preparing" -> {
                holder.tvStatus?.text = "الحالة: جاري التحضير"
                holder.tvStatus?.setTextColor(Color.parseColor("#EF6C00"))

                // زر الحالة الرئيسي يظهر كـ "جاري التحضير" بلون برتقالي
                holder.btnConfirm?.visibility = View.VISIBLE
                holder.btnConfirm?.text = "جاري التحضير"
                holder.btnConfirm?.setBackgroundColor(Color.parseColor("#EF6C00"))
                holder.btnConfirm?.setTextColor(Color.WHITE)
                holder.btnConfirm?.setOnClickListener { onViewClick(order) }

                // زر "مكتمل" بلون أخضر لإتمام الطلب
                holder.btnReady?.visibility = View.VISIBLE
                holder.btnReady?.text = "مكتمل"
                holder.btnReady?.setBackgroundColor(Color.parseColor("#2E7D32"))
                holder.btnReady?.setTextColor(Color.WHITE)
                holder.btnReady?.setOnClickListener { onReadyClick(order) }

                // زر الإلغاء بلون أحمر
                holder.btnCancel?.visibility = View.VISIBLE
                holder.btnCancel?.text = "رفض"
                holder.btnCancel?.setBackgroundColor(Color.parseColor("#C62828"))
                holder.btnCancel?.setTextColor(Color.WHITE)
                holder.btnCancel?.setOnClickListener { onCancelClick(order) }

                holder.btnPrint?.visibility = View.GONE
            }

            "ready", "completed", "done" -> {
                holder.tvStatus?.text = "الحالة: مكتمل"
                holder.tvStatus?.setTextColor(Color.parseColor("#2E7D32"))

                holder.btnConfirm?.visibility = View.GONE
                holder.btnCancel?.visibility = View.GONE

                holder.btnReady?.visibility = View.VISIBLE
                holder.btnReady?.text = "مكتمل"
                holder.btnReady?.setBackgroundColor(Color.parseColor("#2E7D32"))
                holder.btnReady?.setTextColor(Color.WHITE)
                holder.btnReady?.setOnClickListener { onPrintClick(order) }

                holder.btnPrint?.visibility = View.VISIBLE
                holder.btnPrint?.setBackgroundColor(Color.parseColor("#1565C0"))
                holder.btnPrint?.setTextColor(Color.WHITE)
            }

            "cancelled", "canceled", "rejected", "refused" -> {
                holder.tvStatus?.text = "الحالة: مرفوض"
                holder.tvStatus?.setTextColor(Color.parseColor("#C62828"))

                holder.btnConfirm?.visibility = View.GONE
                holder.btnReady?.visibility = View.GONE
                holder.btnCancel?.visibility = View.GONE
                holder.btnPrint?.visibility = View.GONE
            }

            else -> {
                holder.tvStatus?.text = "الحالة: معلق (بانتظار الموافقة)"
                holder.tvStatus?.setTextColor(Color.parseColor("#4A148C"))

                holder.btnConfirm?.visibility = View.VISIBLE
                holder.btnConfirm?.text = "موافقة"
                holder.btnConfirm?.setBackgroundColor(Color.parseColor("#2E7D32"))
                holder.btnConfirm?.setTextColor(Color.WHITE)
                holder.btnConfirm?.setOnClickListener { onConfirmClick(order) }

                holder.btnCancel?.visibility = View.VISIBLE
                holder.btnCancel?.text = "رفض"
                holder.btnCancel?.setBackgroundColor(Color.parseColor("#C62828"))
                holder.btnCancel?.setTextColor(Color.WHITE)
                holder.btnCancel?.setOnClickListener { onCancelClick(order) }

                holder.btnReady?.visibility = View.GONE
                holder.btnPrint?.visibility = View.GONE
            }
        }
    }

    override fun getItemCount(): Int = orders.size
}
