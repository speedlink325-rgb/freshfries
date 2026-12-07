package com.freshfriesiq.orders

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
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
            ordersList,
            onConfirm = { order -> updateOrderStatus(order.id, "confirmed") },
            onCancel = { order -> updateOrderStatus(order.id, "cancelled") }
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

    private fun fetchPendingOrders() {
        val url = "$baseUrl/api_get_pending_orders.php?api_key=$apiKey"
        val request = Request.Builder().url(url).get().build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread {
                    tvStatus.text = "تعذر الاتصال بالسيرفر: ${e.message}"
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful || bodyStr.isEmpty()) {
                    runOnUiThread {
                        tvStatus.text = "خطأ في استجابة السيرفر (${response.code})"
                    }
                    return
                }

                try {
                    val parsed = parseOrders(bodyStr)
                    val currentIds = parsed.map { it.id }.toSet()
                    val hasNewOrders = currentIds.any { it !in knownPendingIds }

                    knownPendingIds = currentIds

                    runOnUiThread {
                        ordersList.clear()
                        ordersList.addAll(parsed)
                        adapter.notifyDataSetChanged()

                        if (parsed.isEmpty()) {
                            tvStatus.text = "لا توجد طلبات معلقة حالياً (المراقبة نشطة)"
                            stopContinuousAlarm()
                        } else {
                            tvStatus.text = "الطلبات الجديدة المعلقة: ${parsed.size}"
                            if (hasNewOrders) {
                                startContinuousAlarm()
                            }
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

    private fun parseOrders(jsonStr: String): List<OrderItem> {
        val root = JSONObject(jsonStr)
        val array: JSONArray = when {
            root.has("orders") -> root.optJSONArray("orders") ?: JSONArray()
            root.has("data") -> root.optJSONArray("data") ?: JSONArray()
            else -> JSONArray()
        }

        val result = mutableListOf<OrderItem>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id", obj.optString("order_id", "$i"))
            val customer = obj.optString("customer_name", obj.optString("name", "زبون"))
            val phone = obj.optString("phone", obj.optString("customer_phone", ""))
            val total = obj.optString("total", obj.optString("total_price", ""))
            val items = obj.optString("items", obj.optString("details", obj.optString("notes", "")))

            val detailsText = buildString {
                if (phone.isNotBlank()) append("الهاتف: $phone\n")
                if (total.isNotBlank()) append("المجموع: $total\n")
                if (items.isNotBlank()) append("التفاصيل: $items")
            }.trim()

            result.add(
                OrderItem(
                    id = id,
                    customerName = customer,
                    phone = phone,
                    total = total,
                    details = if (detailsText.isBlank()) "طلب رقم #$id" else detailsText
                )
            )
        }
        return result
    }

    private fun updateOrderStatus(orderId: String, status: String) {
        val url = "$baseUrl/api_update_order_status.php"
        val formBody = FormBody.Builder()
            .add("api_key", apiKey)
            .add("order_id", orderId)
            .add("status", status)
            .build()

        val request = Request.Builder().url(url).post(formBody).build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "فشل تحديث الطلب: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                runOnUiThread {
                    val msg = if (status == "confirmed") "تم تأكيد الطلب #$orderId" else "تم إلغاء الطلب #$orderId"
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                    stopContinuousAlarm()
                    fetchPendingOrders()
                }
            }
        })
    }

    private fun startContinuousAlarm() {
        if (isAlarmPlaying) return
        isAlarmPlaying = true
        btnStopAlarm.visibility = View.VISIBLE

        try {
            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

            mediaPlayer = MediaPlayer().apply {
                setDataSource(this@MainActivity, alarmUri)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                isLooping = true
                prepare()
                start()
            }
        } catch (_: Exception) {
        }

        triggerVibration()
    }

    private fun triggerVibration() {
        val pattern = longArrayOf(0, 700, 300, 700, 300)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            val vibrator = vibratorManager.defaultVibrator
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0))
        } else {
            @Suppress("DEPRECATION")
            val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                @Suppress("DEPRECATION")
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, 0)
            }
        }
    }

    private fun stopContinuousAlarm() {
        isAlarmPlaying = false
        btnStopAlarm.visibility = View.GONE

        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vibratorManager.defaultVibrator.cancel()
        } else {
            @Suppress("DEPRECATION")
            val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            @Suppress("DEPRECATION")
            vibrator.cancel()
        }
    }

    inner class OrdersAdapter(
        private val items: List<OrderItem>,
        private val onConfirm: (OrderItem) -> Unit,
        private val onCancel: (OrderItem) -> Unit
    ) : RecyclerView.Adapter<OrdersAdapter.OrderViewHolder>() {

        inner class OrderViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val tvHeader: TextView = view.findViewById(R.id.tvOrderHeader)
            val tvDetails: TextView = view.findViewById(R.id.tvOrderDetails)
            val btnConfirm: Button = view.findViewById(R.id.btnConfirm)
            val btnCancel: Button = view.findViewById(R.id.btnCancel)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): OrderViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_order, parent, false)
            return OrderViewHolder(view)
        }

        override fun onBindViewHolder(holder: OrderViewHolder, position: Int) {
            val order = items[position]
            holder.tvHeader.text = "طلب #${order.id} - ${order.customerName}"
            holder.tvDetails.text = order.details
            holder.btnConfirm.setOnClickListener { onConfirm(order) }
            holder.btnCancel.setOnClickListener { onCancel(order) }
        }

        override fun getItemCount(): Int = items.size
    }
}
