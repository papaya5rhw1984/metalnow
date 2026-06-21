package com.ryu.metalnow

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import android.widget.RemoteViews
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * 홈 화면 위젯 — 금(XAU) 1돈 시세 한 줄 + 전일 종가 대비 등락.
 * 데이터는 본체 앱과 동일한 SharedPreferences("metalnow") 키(prev_XAU/last_XAU/obsDate)를 공유해
 * 앱·위젯이 같은 전일 종가 기준으로 동작한다. 네트워크는 무키(gold-api/open.er-api)만 사용.
 */
class MetalWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> renderCached(context, mgr, id) }  // 저장값 즉시 표시
        refreshAsync(context)                                  // 백그라운드 갱신
    }

    companion object {
        private const val PREFS = "metalnow"
        private const val GRAMS_PER_OZT = 31.1034768
        private const val GRAMS_PER_DON = 3.75
        private const val FALLBACK_KRW = 1380.0

        private fun dayKey() = SimpleDateFormat("yyyyMMdd", Locale.KOREA).format(Date())

        private fun httpGet(urlStr: String): String? = try {
            val con = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000; readTimeout = 7000; requestMethod = "GET"
            }
            if (con.responseCode == 200) con.inputStream.bufferedReader().use { it.readText() } else null
        } catch (e: Exception) { null }

        /** 백그라운드 스레드에서 시세를 받아 prefs 갱신 후 모든 위젯 다시 그림. */
        fun refreshAsync(context: Context) {
            val appCtx = context.applicationContext
            thread {
                val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val now = System.currentTimeMillis()
                // 위젯 자체 throttle: 50초 내 중복 호출 방지(본체 60초 2회 규칙과 충돌 최소화)
                if (now - prefs.getLong("widgetFetch", 0L) > 50_000) {
                    val gold = httpGet("https://api.gold-api.com/price/XAU")
                    val price = gold?.let {
                        try { JSONObject(it).optDouble("price", 0.0) } catch (e: Exception) { 0.0 }
                    } ?: 0.0
                    if (price > 0) {
                        var usdKrw = prefs.getString("wKrw", null)?.toDoubleOrNull() ?: FALLBACK_KRW
                        httpGet("https://open.er-api.com/v6/latest/USD")?.let { fx ->
                            try {
                                val o = JSONObject(fx)
                                if (o.optString("result") == "success")
                                    usdKrw = o.getJSONObject("rates").optDouble("KRW", usdKrw)
                            } catch (e: Exception) { /* keep */ }
                        }
                        // 전일 종가 롤(앱과 동일 로직/키)
                        val today = dayKey()
                        val storedDate = prefs.getString("obsDate", null)
                        val newDay = storedDate != null && storedDate != today
                        val ref = when {
                            storedDate == null -> price
                            newDay -> prefs.getString("last_XAU", null)?.toDoubleOrNull() ?: price
                            else -> prefs.getString("prev_XAU", null)?.toDoubleOrNull() ?: price
                        }
                        prefs.edit()
                            .putString("prev_XAU", ref.toString())
                            .putString("last_XAU", price.toString())
                            .putString("obsDate", today)
                            .putString("wKrw", usdKrw.toString())
                            .putLong("widgetFetch", now)
                            .apply()
                    }
                }
                renderAll(appCtx)
            }
        }

        private fun renderAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, MetalWidgetProvider::class.java))
            ids.forEach { renderCached(context, mgr, it) }
        }

        private fun renderCached(context: Context, mgr: AppWidgetManager, id: Int) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val usdOzt = prefs.getString("last_XAU", null)?.toDoubleOrNull() ?: 0.0
            val usdKrw = prefs.getString("wKrw", null)?.toDoubleOrNull() ?: FALLBACK_KRW
            val prev = prefs.getString("prev_XAU", null)?.toDoubleOrNull() ?: 0.0

            val views = RemoteViews(context.packageName, R.layout.widget_metal)
            if (usdOzt > 0) {
                val don = usdOzt / GRAMS_PER_OZT * GRAMS_PER_DON * usdKrw
                views.setTextViewText(R.id.w_price, String.format(Locale.US, "%,.0f원/돈", don))
                if (prev > 0) {
                    val pct = (usdOzt / prev - 1) * 100
                    val (arrow, color) = when {
                        pct >= 0.01 -> "▲" to Color.parseColor("#E0574D")
                        pct <= -0.01 -> "▼" to Color.parseColor("#4D90E0")
                        else -> "≈" to Color.parseColor("#9AA0A6")
                    }
                    views.setTextViewText(R.id.w_change, String.format(Locale.US, "%s %.2f%%", arrow, abs(pct)))
                    views.setTextColor(R.id.w_change, color)
                } else {
                    views.setTextViewText(R.id.w_change, "")
                }
            } else {
                views.setTextViewText(R.id.w_price, "불러오는 중…")
                views.setTextViewText(R.id.w_change, "")
            }
            // 탭 → 앱 열기
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { open ->
                val pi = PendingIntent.getActivity(
                    context, 0, open,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                views.setOnClickPendingIntent(R.id.w_root, pi)
            }
            mgr.updateAppWidget(id, views)
        }
    }
}
