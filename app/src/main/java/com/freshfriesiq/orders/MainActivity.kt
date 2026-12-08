package com.freshfriesiq.orders

import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
    val details: String
)

class MainActivity : AppCompatActivity() {

    private val baseUrl = "https://freshfriesiq.com"
    private val ordersEndpoint = "/api_get_pending_orders.php"
    private val updateOrderEndpoint = "/home/api_update_order.php"
    private val apiKey = "speedlink147"
    private val pollIntervalMs = 5000L

    private val client = OkHttpClient()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ordersList = mutableListOf<OrderItem>()
    private lateinit var adapter: OrdersAdapter

    private lateinit var tvStatus: TextView
    private lateinit var btnStopAlarm: Button
    private lateinit var rvOrders: RecyclerView

    private var mediaPlayer: MediaPlayer? = null
    private var isAlarmPlaying = false
    private var knownPendingIds = setOf<String>()

    private val pollRunnable = object : Runnable {
        override fun run() {
            fetchPendingOrders()
            mainHandler.postDelayed(this, pollIntervalMs)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        btnStopAlarm = findViewById(R.id.btnStopAlarm)
        rvOrders = findViewById(R.id.rvOrders)

        adapter = OrdersAdapter(
            orders = ordersList,
            onViewClick = { order -> showOrderDialog(order) },
            onConfirmClick = { order -> updateOrderStatus(order.id, "confirmed") },
            onCancelClick = { order -> updateOrderStatus(order.id, "cancelled") }
        )
        rvOrders.layoutManager = LinearLayoutManager(this)
        rvOrders.adapter = adapter

        btnStopAlarm.setOnClickListener {
            stopContinuousAlarm()
        }
    }

    override fun onResume() {
        super.onResume()
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.post(pollRunnable)
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(pollRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        stopContinuousAlarm()
        mainHandler.removeCallbacks(pollRunnable)
    }

    private fun showOrderDialog(order: OrderItem) {
        val message = buildString {
            append("الزبون: ${order.customerName}\n")
            if (order.phone.isNotBlank()) append("الهاتف: ${order.phone}\n")
            if (order.total.isNotBlank()) append("الإجمالي: ${order.total}\n")
            if (order.details.isNotBlank()) append("التفاصيل:\n${order.details}")
        }.trim()

        AlertDialog.Builder(this)
            .setTitle("تفاصيل الطلب #${order.id}")
            .setMessage(message)
            .setPositiveButton("موافقة") { _, _ ->
                updateOrderStatus(order.id, "confirmed")
            }
            .setNegativeButton("رفض") { _, _ ->
                updateOrderStatus(order.id, "cancelled")
            }
            .setNeutralButton("إغلاق", null)
            .show()
    }

    private fun fetchPendingOrders() {
        val cleanBase = baseUrl.trimEnd('/')
        val cleanPath = if (ordersEndpoint.startsWith("/")) ordersEndpoint else "/$ordersEndpoint"
        val url = "$cleanBase$cleanPath?api_key=$apiKey"

        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread {
                    tvStatus.text = "تعذر الاتصال بالسيرفر: ${e.message ?: "خطأ شبكة"}"
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val bodyStr = response.body?.string().orEmpty()
                val code = response.code

                if (!response.isSuccessful) {
                    runOnUiThread {
                        tvStatus.text = "خطأ في استجابة السيرفر ($code)"
                    }
                    return
                }

                try {
                    val parsedOrders = parseOrdersJson(bodyStr)
                    val currentIds = parsedOrders.map { it.id }.toSet()
                    val hasNewOrder = currentIds.any { it !in knownPendingIds }

                    knownPendingIds = currentIds

                    runOnUiThread {
                        ordersList.clear()
                        ordersList.addAll(parsedOrders)
                        adapter.notifyDataSetChanged()
                        tvStatus.text = "متصل - عدد الطلبات المعلقة: ${ordersList.size}"

                        if (hasNewOrder && ordersList.isNotEmpty()) {
                            startContinuousAlarm()
                        } else if (ordersList.isEmpty()) {
                            stopContinuousAlarm()
                        }
                    }
                } catch (ex: Exception) {
                    runOnUiThread {
                        tvStatus.text = "خطأ في قراءة بيانات الطلبات"
                    }
                }
            }
        })
    }

    private fun parseOrdersJson(jsonText: String): List<OrderItem> {
        val result = mutableListOf<OrderItem>()
        if (jsonText.isBlank()) return result

        val rootObj = JSONObject(jsonText)
        val array: JSONArray = when {
            rootObj.has("orders") && rootObj.optJSONArray("orders") != null -> rootObj.getJSONArray("orders")
            rootObj.has("data") && rootObj.optJSONArray("data") != null -> rootObj.getJSONArray("data")
            else -> JSONArray()
        }

        for (i in 0 until array.length()) {
            val itemObj = array.optJSONObject(i) ?: continue
            val id = itemObj.optString("id", "${i + 1}")
            val customerName = itemObj.optString("customer_name", itemObj.optString("name", "زبون"))
            val phone = itemObj.optString("phone", "")
            val total = itemObj.optString("total", "0")
            val details = itemObj.optString("details", itemObj.optString("items", ""))

            result.add(
                OrderItem(
                    id = id,
                    customerName = customerName,
                    phone = phone,
                    total = total,
                    details = details
                )
            )
        }
        return result
    }

    private fun startContinuousAlarm() {
        if (isAlarmPlaying) return
        try {
            val alarmUri = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM)
                ?: android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)

            mediaPlayer = MediaPlayer().apply {
                setDataSource(this@MainActivity, alarmUri)
                isLooping = true
                prepare()
                start()
            }
            isAlarmPlaying = true
        } catch (_: Exception) {
            Toast.makeText(this, "طلب جديد وصل", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopContinuousAlarm() {
        try {
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        } catch (_: Exception) {
        } finally {
            mediaPlayer = null
            isAlarmPlaying = false
        }
    }

    private fun updateOrderStatus(orderId: String, newStatus: String) {
        val cleanBase = baseUrl.trimEnd('/')
        val cleanPath = if (updateOrderEndpoint.startsWith("/")) updateOrderEndpoint else "/$updateOrderEndpoint"
        val url = "$cleanBase$cleanPath"

        val formBody = FormBody.Builder()
            .add("api_key", apiKey)
            .add("order_id", orderId)
            .add("status", newStatus)
            .build()

        val request = Request.Builder()
            .url(url)
            .post(formBody)
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post {
                    Toast.makeText(this@MainActivity, "فشل الاتصال بالسيرفر", Toast.LENGTH_SHORT).show()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val bodyText = response.body?.string().orEmpty()
                mainHandler.post {
                    if (response.isSuccessful && bodyText.contains("\"success\":true")) {
                        val msg = if (newStatus == "confirmed") "تم تأكيد الطلب" else "تم إلغاء الطلب"
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                        fetchPendingOrders()
                    } else {
                        Toast.makeText(this@MainActivity, "تعذر تحديث الطلب", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        })
    }
}
