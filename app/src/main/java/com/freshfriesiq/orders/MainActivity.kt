package com.freshfriesiq.orders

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
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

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

    private var client: OkHttpClient? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ordersList = mutableListOf<OrderItem>()
    private var adapter: OrdersAdapter? = null

    private var tvStatus: TextView? = null
    private var btnStopAlarm: Button? = null
    private var rvOrders: RecyclerView? = null

    private var mediaPlayer: MediaPlayer? = null
    private var isAlarmPlaying = false
    private var knownPendingIds = setOf<String>()

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            try {
                fetchPendingOrders()
            } catch (e: Exception) {
                tvStatus?.text = "خطأ في المؤقت: ${e.javaClass.simpleName}:${e.message}"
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
