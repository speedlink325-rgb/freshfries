package com.freshfriesiq.orders

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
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

data class OrderItem(
    val id: String,
    val customerName: String,
    val phone: String,
    val total: String,
    val details: String,
    val status: String = "pending"
)

class MainActivity : AppCompatActivity() {

    private val baseUrl = "https://freshfriesiq.com"
    private val ordersEndpoint = "/api_get_pending_orders.php"
    private val updateOrderEndpoint = "/api_update_order.php"
    private val apiKey = "speedlink147"
    private val pollIntervalMs = 5000L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ordersList = mutableListOf<OrderItem>()
    private var adapter: OrdersAdapter? = null

    private var tvStatus: TextView? = null
    private var btnStopAlarm: Button? = null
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
            rvOrders = findViewById(R.id.rvOrders)

            val ordersAdapter = OrdersAdapter(
                orders = ordersList,
                onViewClick = { order -> showOrderDialog(order) },
                onConfirmClick = { order -> updateOrderStatus(order.id, "accepted") },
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
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun showOrderDialog(order: OrderItem) {
        if (isFinishing || isDestroyed) return
        try {
            val message = buildString {
                append("الزبون: ${order.customerName}\n")
                append("الحالة: ${order.status}\n")
                if (order.phone.isNotBlank()) append("الهاتف: ${order.phone}\n")
                if (order.total.isNotBlank()) append("الإجمالي: ${order.total}\n")
                if (order.details.isNotBlank()) append("التفاصيل:\n${order.details}")
            }.trim()

            val builder = AlertDialog.Builder(this)
                .setTitle("تفاصيل الطلب #${order.id}")
                .setMessage(message)

            when (order.status.lowercase().trim()) {
                "accepted", "confirmed", "preparing" -> {
                    builder.setPositiveButton("جاهز") { _, _ ->
                        updateOrderStatus(order.id, "ready")
                    }
                    builder.setNegativeButton("رفض") { _, _ ->
                        updateOrderStatus(order.id, "cancelled")
                    }
                }
                "ready", "completed", "done" -> {
                    builder.setPositiveButton("طباعة") { _, _ ->
                        printThermalReceipt(order)
                    }
                }
                else -> {
                    builder.setPositiveButton("موافقة") { _, _ ->
                        updateOrderStatus(order.id, "accepted")
                    }
                    builder.setNegativeButton("رفض") { _, _ ->
                        updateOrderStatus(order.id, "cancelled")
                    }
                }
            }

            builder.setNeutralButton("إغلاق", null).show()
        } catch (t: Throwable) {
            Toast.makeText(
