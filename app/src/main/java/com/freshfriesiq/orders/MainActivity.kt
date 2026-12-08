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

data class OrderItem(
    val id: String,
    val customerName: String,
    val phone: String,
    val total: String,
    val details: String,
    val status: String = "pending"
)

class MainActivity : AppCompatActivity() {

    private val pollIntervalMs = 5000L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ordersList = mutableListOf<OrderItem>()
    private var adapter: OrdersAdapter? = null

    private var tvStatus: TextView? = null
    private var btnStopAlarm: Button? = null
    private var rvOrders: RecyclerView? = null

    private var mediaPlayer: MediaPlayer? = null
    private var isAlarmPlaying = false
    private var tickCount = 0

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            try {
                tickCount++
                tvStatus?.text = "نبض المؤقت رقم $tickCount - مستقر"
            } catch (t: Throwable) {
                tvStatus?.text = "خطأ مؤقت: ${t.javaClass.simpleName}: ${t.message}"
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

            tvStatus?.text = "تم تحميل الواجهة - انتظار المؤقت..."
        } catch (t: Throwable) {
            Toast.makeText(this, "خطأ تهيئة: ${t.javaClass.simpleName}: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        try {
            mainHandler.removeCallbacks(pollRunnable)
            mainHandler.postDelayed(pollRunnable, 1200L)
        } catch (t: Throwable) {
            tvStatus?.text = "خطأ onResume: ${t.message}"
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
            Toast.makeText(this, "تعذر فتح تفاصيل الطلب: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun printThermalReceipt(order: OrderItem) {
        try {
            val safeDetails = order.details
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\n", "<br>")

            val phoneBlock = if (order.phone.isNotBlank()) {
                "<div><span class=\"bold\">الهاتف:</span> ${order.phone}</div>"
            } else {
                ""
            }

            val htmlReceipt = """
                <!DOCTYPE html>
                <html dir="rtl" lang="ar">
                <head>
                    <meta charset="UTF-8">
                    <style>
                        @page {
                            size: 58mm auto;
                            margin: 1mm;
                        }
                        * {
                            box-sizing: border-box;
                            word-wrap: break-word;
                            overflow-wrap: break-word;
                        }
                        body {
                            width: 56mm;
                            margin: 0 auto;
                            padding: 0 1mm 8mm 1mm;
                            font-family: Tahoma, Arial, sans-serif;
                            font-size: 11px;
                            line-height: 1.35;
                            color: #000;
                        }
                        .center { text-align: center; }
                        .bold { font-weight: bold; }
                        .title { font-size: 13px; font-weight: bold; margin-bottom: 2px; }
                        .hr { border-top: 1px dashed #000; margin: 4px 0; }
                        .total { font-size: 12px; font-weight: bold; margin-top: 4px; }
                    </style>
                </head>
                <body>
                    <div class="center title">فريش فرايز - Fresh Fries</div>
                    <div class="center bold">طلب رقم #${order.id} - جاهز</div>
                    <div class="hr"></div>
                    <div><span class="bold">الزبون:</span> ${order.customerName}</div>
                    $phoneBlock
                    <div class="hr"></div>
                    <div>$safeDetails</div>
                    <div class="hr"></div>
                    <div class="total">الإجمالي: ${order.total}</div>
                    <div class="center" style="margin-top:6px;">شكراً لاختياركم فريش فرايز</div>
                </body>
                </html>
            """.trimIndent()

            val printWebView = WebView(this)
            printWebView.settings.defaultTextEncodingName = "UTF-8"
            printWebView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (isFinishing || isDestroyed) return
                    try {
                        val printManager = getSystemService(PRINT_SERVICE) as? PrintManager ?: return
                        val jobName = "FreshFries_Order_${order.id}"
                        val printAdapter = view?.createPrintDocumentAdapter(jobName) ?: return
                        val attributes = PrintAttributes.Builder()
                            .setMediaSize(PrintAttributes.MediaSize.ISO_A7)
                            .setResolution(PrintAttributes.Resolution("POS_58MM", "Thermal POS 58mm", 203, 203))
                            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                            .build()
                        printManager.print(jobName, printAdapter, attributes)
                    } catch (t: Throwable) {
                        Toast.makeText(this@MainActivity, "خطأ أثناء الطباعة: ${t.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            printWebView.loadDataWithBaseURL(null, htmlReceipt, "text/html", "UTF-8", null)
        } catch (t: Throwable) {
            Toast.makeText(this, "تعذر فتح الطباعة: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startContinuousAlarm() {
        if (isFinishing || isDestroyed) return
        if (isAlarmPlaying) {
            btnStopAlarm?.visibility = View.VISIBLE
            return
        }
        try {
            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

            if (alarmUri == null) {
                Toast.makeText(this, "طلب جديد وصل", Toast.LENGTH_SHORT).show()
                return
            }

            val player = MediaPlayer()
            player.setDataSource(this@MainActivity, alarmUri)
            player.isLooping = true
            player.prepare()
            player.start()

            mediaPlayer = player
            isAlarmPlaying = true
            btnStopAlarm?.visibility = View.VISIBLE
        } catch (_: Throwable) {
            stopContinuousAlarm()
            Toast.makeText(this, "طلب جديد وصل", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopContinuousAlarm() {
        try {
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        } catch (_: Throwable) {
        } finally {
            mediaPlayer = null
            isAlarmPlaying = false
            if (!isFinishing && !isDestroyed) {
                btnStopAlarm?.visibility = View.GONE
            }
        }
    }

    private fun updateOrderStatus(orderId: String, newStatus: String) {
        Toast.makeText(this, "وضع الفحص: تحديث #$orderId -> $newStatus", Toast.LENGTH_SHORT).show()
    }
}
