package com.ryu.metalnow

import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ryu.metalnow.ui.AppTheme
import com.ryu.metalnow.ui.Brand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MetalApp()
                }
            }
        }
    }
}

/* ───────────────────────── 도메인 모델 ───────────────────────── */

private data class Metal(
    val symbol: String,   // XAU / XAG / XPT / XPD
    val koName: String,
    val emoji: String,
    val accent: Color
)

private val METALS = listOf(
    Metal("XAU", "금",     "🥇", Color(0xFFE6B33D)),
    Metal("XAG", "은",     "🥈", Color(0xFFC0C7D1)),
    Metal("XPT", "백금",   "⚪", Color(0xFFB8C4CC)),
    Metal("XPD", "팔라듐", "🔘", Color(0xFFA9B7A0))
)

// USD/oz 내장 폴백(부정확 — 오프라인 첫 실행 대비)
private val FALLBACK_USD = mapOf("XAU" to 2350.0, "XAG" to 30.0, "XPT" to 1000.0, "XPD" to 1000.0)
private const val FALLBACK_KRW = 1380.0   // USD→KRW 폴백

private const val GRAMS_PER_OZT = 31.1034768   // 1 트로이온스 = 31.1035 g
private const val GRAMS_PER_DON = 3.75          // 1 돈 = 3.75 g

private data class MetalPrice(val usdPerOzt: Double, val updatedUnix: Long)

/** 단위 환산 — KRW 기준 */
private fun krwPerGram(usdPerOzt: Double, usdKrw: Double) = usdPerOzt / GRAMS_PER_OZT * usdKrw
private fun krwPerDon(usdPerOzt: Double, usdKrw: Double) = krwPerGram(usdPerOzt, usdKrw) * GRAMS_PER_DON

private fun fmtKrw(v: Double): String = String.format(Locale.US, "%,.0f", v)
private fun fmtUsd(v: Double): String =
    if (v >= 100) String.format(Locale.US, "%,.0f", v) else String.format(Locale.US, "%,.2f", v)
private fun fmtTime(unix: Long): String =
    if (unix <= 0) "—" else SimpleDateFormat("MM/dd HH:mm", Locale.KOREA).format(Date(unix * 1000))
// 등락 기준 날짜 키 (날짜가 바뀌면 전일 종가 갱신)
private fun dayKey(): String = SimpleDateFormat("yyyyMMdd", Locale.KOREA).format(Date())

/* ───────────────────────── 화면 ───────────────────────── */

@Composable
private fun MetalApp() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("metalnow", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    // 60초 슬라이딩 윈도우 내 최대 2회 호출 (새로고침/복귀/예약 모두 합산, 옵션변경 제외)
    val refreshTimes = remember { mutableListOf<Long>() }

    // 시세 상태 (심볼 → MetalPrice)
    var prices by remember {
        mutableStateOf(FALLBACK_USD.mapValues { MetalPrice(it.value, 0L) })
    }
    var usdKrw by remember { mutableStateOf(FALLBACK_KRW) }
    var prevDon by remember { mutableStateOf<Map<String, Double>>(emptyMap()) }  // 직전 1돈 KRW (변동 화살표용)
    var prevClose by remember { mutableStateOf<Map<String, Double>>(emptyMap()) }  // 전일 종가(직전일 마지막 시세) USD/oz — 등락 기준

    var live by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var lastUnix by remember { mutableStateOf(0L) }
    var note by remember { mutableStateOf("저장된 시세") }

    // 단위 선택: 0=1돈(3.75g) · 1=1g · 2=1온스(USD)
    var unit by remember { mutableIntStateOf(prefs.getInt("unit", 0)) }
    var showInfo by remember { mutableStateOf(false) }

    fun cacheKey() = "cache"

    fun applyCache(json: String): Boolean {
        return try {
            val o = JSONObject(json)
            val m = HashMap<String, MetalPrice>()
            val arr = o.getJSONObject("metals")
            METALS.forEach { mt ->
                if (arr.has(mt.symbol)) {
                    val mo = arr.getJSONObject(mt.symbol)
                    m[mt.symbol] = MetalPrice(mo.getDouble("usd"), mo.optLong("t", 0L))
                }
            }
            if (m.isEmpty()) return false
            prices = m
            usdKrw = o.optDouble("usdKrw", FALLBACK_KRW)
            lastUnix = o.optLong("saved", 0L)
            true
        } catch (e: Exception) { false }
    }

    fun refresh(silent: Boolean = false) {
        if (loading) return
        val now = System.currentTimeMillis()
        refreshTimes.removeAll { now - it > 60_000 }
        if (refreshTimes.size >= 2) {
            if (!silent) {
                val waitSec = ((60_000 - (now - refreshTimes.first())) / 1000) + 1
                Toast.makeText(ctx, "잠시 후 다시 시도해주세요 (${waitSec}초)", Toast.LENGTH_SHORT).show()
            }
            return
        }
        refreshTimes.add(now)
        loading = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { fetchAll() }
            if (result != null) {
                // 직전 1돈값 보관(변동 표시)
                prevDon = METALS.associate { it.symbol to krwPerDon(prices[it.symbol]?.usdPerOzt ?: 0.0, usdKrw) }
                prices = result.metals
                usdKrw = result.usdKrw
                live = true
                lastUnix = System.currentTimeMillis() / 1000
                note = "실시간"
                // 전일 종가 대비 등락(무키): 날짜가 바뀌면 '직전일 마지막으로 받은 시세'를 전일 종가로 사용
                run {
                    val today = dayKey()
                    val storedDate = prefs.getString("obsDate", null)
                    val newDay = storedDate != null && storedDate != today
                    val e = prefs.edit()
                    val map = HashMap<String, Double>()
                    result.metals.forEach { (sym, p) ->
                        val ref = when {
                            storedDate == null -> p.usdPerOzt                                                  // 최초 실행: 비교 대상 없음 → 0%
                            newDay -> prefs.getString("last_$sym", null)?.toDoubleOrNull() ?: p.usdPerOzt        // 새 날: 어제 마지막 시세 = 전일 종가
                            else -> prefs.getString("prev_$sym", null)?.toDoubleOrNull() ?: p.usdPerOzt          // 같은 날: 기존 전일 종가 유지
                        }
                        e.putString("prev_$sym", ref.toString())            // 전일 종가 기준
                        e.putString("last_$sym", p.usdPerOzt.toString())     // 오늘 마지막으로 받은 시세
                        map[sym] = ref
                    }
                    e.putString("obsDate", today)
                    e.putString("wKrw", usdKrw.toString())                   // 위젯이 쓰는 환율 공유
                    e.apply()
                    prevClose = map
                }
                MetalWidgetProvider.refreshAsync(ctx)  // 위젯도 최신값으로 갱신
                // 캐시 저장
                val o = JSONObject()
                val metalsObj = JSONObject()
                result.metals.forEach { (sym, p) ->
                    metalsObj.put(sym, JSONObject().put("usd", p.usdPerOzt).put("t", p.updatedUnix))
                }
                o.put("metals", metalsObj).put("usdKrw", result.usdKrw).put("saved", lastUnix)
                prefs.edit().putString(cacheKey(), o.toString()).apply()
            } else {
                live = false
                note = if (lastUnix > 0) "오프라인 — ${fmtTime(lastUnix)} 저장값" else "오프라인(내장 기본값 · 부정확)"
                if (!silent) Toast.makeText(ctx, "네트워크 오류 · 저장값 표시", Toast.LENGTH_SHORT).show()
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        prefs.getString(cacheKey(), null)?.let {
            if (applyCache(it)) note = "저장된 시세 (${fmtTime(lastUnix)})"
        }
        // 저장된 전일 종가 기준이 있으면 즉시 로드(캐시 시세에도 화살표 표시; 직후 refresh가 날짜 경과 시 보정)
        prevClose = METALS.mapNotNull { mt ->
            prefs.getString("prev_${mt.symbol}", null)?.toDoubleOrNull()?.let { mt.symbol to it }
        }.toMap()
        refresh(silent = true)
    }

    // 화면 복귀 시 5분 넘었으면 조용히 갱신
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                val now = System.currentTimeMillis() / 1000
                if (lastUnix > 0 && now - lastUnix > 300 && !loading) refresh(silent = true)
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    // 5분마다 자동 갱신 (throttle 가드가 실제 호출 제한)
    LaunchedEffect(lastUnix) {
        delay(300_000)
        refresh(silent = true)
    }

    Column(Modifier.fillMaxSize()) {
        // 헤더
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 18.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("🥇 금·은 시세", Modifier.weight(1f), fontSize = 23.sp, fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.3).sp, color = MaterialTheme.colorScheme.onBackground)
            if (loading) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Brand.Gold)
                }
            } else {
                Box(
                    Modifier.clip(CircleShape).clickable { refresh() }
                        .background(Brand.Gold.copy(alpha = 0.14f))
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text("새로고침", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Brand.Gold)
                }
            }
        }

        // 상태 표시줄
        StatusBar(live = live, loading = loading, note = note, usdKrw = usdKrw, lastUnix = lastUnix)

        // 단위 선택 (세그먼트 토글)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                .padding(4.dp)
        ) {
            listOf("1돈 · 3.75g", "1g", "1온스 ($)").forEachIndexed { i, label ->
                val sel = unit == i
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(9.dp))
                        .background(if (sel) Brand.Gold.copy(alpha = 0.20f) else Color.Transparent)
                        .clickable { unit = i; prefs.edit().putInt("unit", i).apply() }   // 옵션변경: throttle 예외
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, fontSize = 12.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        color = if (sel) Brand.GoldSoft else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(METALS) { mt ->
                MetalCard(mt, prices[mt.symbol], usdKrw, unit, prevClose[mt.symbol])
            }
            item {
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                        .clickable { showInfo = true }.padding(14.dp)
                ) {
                    Text(
                        "ⓘ 본 시세는 국제 현물(USD/온스) 기준의 참고용 표시 전용 정보입니다. 매매·투자 권유가 아닙니다. 자세히 →",
                        fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showInfo) InfoDialog(usdKrw) { showInfo = false }
}

@Composable
private fun StatusBar(live: Boolean, loading: Boolean, note: String, usdKrw: Double, lastUnix: Long) {
    val dotColor = if (live) Brand.Live else Brand.Saved
    val stateLabel = if (live) "실시간" else "저장값"
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 상태 배지
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).background(dotColor.copy(alpha = 0.16f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
            Spacer(Modifier.width(5.dp))
            Text(stateLabel, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = dotColor)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            note + (if (live) " · 환율 ${fmtKrw(usdKrw)}원 · ${fmtTime(lastUnix)}" else ""),
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        if (loading) {
            Spacer(Modifier.width(6.dp))
            Text("갱신 중…", fontSize = 11.sp, color = Brand.Gold)
        }
    }
}

@Composable
private fun MetalCard(mt: Metal, p: MetalPrice?, usdKrw: Double, unit: Int, prevCloseVal: Double?) {
    val usdOzt = p?.usdPerOzt ?: 0.0
    val (mainLabel, mainValue) = when (unit) {
        0 -> "1돈 · 3.75g" to "${fmtKrw(krwPerDon(usdOzt, usdKrw))} 원"
        1 -> "1g" to "${fmtKrw(krwPerGram(usdOzt, usdKrw))} 원"
        else -> "1 트로이온스" to "$ ${fmtUsd(usdOzt)}"
    }
    // 등락: 전일 종가(USD/oz) 대비 — 순수 금속 변동(환율 영향 제외)
    val chg: Triple<String, Color, String>? = prevCloseVal?.takeIf { it > 0 && usdOzt > 0 }?.let {
        val pct = (usdOzt / it - 1) * 100
        when {
            pct >= 0.01 -> Triple("▲", Brand.Up, String.format(Locale.US, "%.2f%%", pct))
            pct <= -0.01 -> Triple("▼", Brand.Down, String.format(Locale.US, "%.2f%%", kotlin.math.abs(pct)))
            else -> Triple("≈", Brand.Flat, "0.00%")
        }
    }

    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, mt.accent.copy(alpha = 0.28f), RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 금속 원형 배지 — 액센트 링 + 채움
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .background(mt.accent.copy(alpha = 0.16f))
                .border(1.5.dp, mt.accent.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center
        ) { Text(mt.emoji, fontSize = 24.sp) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(mt.koName, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.width(7.dp))
                Text(mt.symbol, fontSize = 10.sp, fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (chg != null) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(6.dp)).background(chg.second.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("오늘 ${chg.first} ${chg.third}", fontSize = 10.sp, fontWeight = FontWeight.Bold,
                            color = chg.second)
                    }
                }
            }
            Text(mainLabel, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 3.dp))
            Text(mainValue, fontSize = 25.sp, fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.5).sp, color = mt.accent,
                modifier = Modifier.padding(top = 1.dp))
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
            Spacer(Modifier.height(7.dp))
            // 보조 표시: 다른 두 단위 요약
            val gram = fmtKrw(krwPerGram(usdOzt, usdKrw))
            val ozt = fmtUsd(usdOzt)
            Text("1g ${gram}원  ·  1oz \$$ozt", fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun InfoDialog(usdKrw: Double, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("닫기") } },
        title = { Text("시세 안내") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "• 금(XAU)·은(XAG)·백금(XPT)·팔라듐(XPD)의 국제 현물 가격(USD/트로이온스)을 무료·무키 공개 데이터(gold-api.com)에서 가져와 표시합니다.\n\n" +
                    "• 원화(KRW) 환산은 공개 환율 데이터(open.er-api.com)의 USD→KRW(현재 약 ${fmtKrw(usdKrw)}원)를 적용한 단순 계산값으로, 국내 금은방·거래소의 실제 매입/매도가와 다를 수 있습니다.\n\n" +
                    "• 단위: 1 트로이온스 = 31.1035g, 1돈 = 3.75g.\n\n" +
                    "• 등락(▲▼%)은 전일 종가 대비 국제가(USD/oz) 변동입니다. 무료 데이터 특성상 공식 종가가 아니라 '앱이 직전 거래일 마지막으로 받아둔 시세'를 전일 종가로 사용하며, 환율 영향은 제외한 순수 금속 변동입니다.\n\n" +
                    "• 본 앱은 시세 표시 전용입니다. 매매·주문·투자 자문을 제공하지 않으며, 어떠한 매매 권유도 아닙니다. 투자 판단과 책임은 이용자 본인에게 있습니다.\n\n" +
                    "• 개인정보를 수집하지 않으며, 시세·환율 조회 외 네트워크 통신을 하지 않습니다. 호출은 60초당 최대 2회로 제한합니다.",
                    fontSize = 13.sp
                )
            }
        }
    )
}

/* ───────────────────────── 네트워크 ───────────────────────── */

private data class AllData(val metals: Map<String, MetalPrice>, val usdKrw: Double)

private fun httpGet(urlStr: String): String? {
    return try {
        val con = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 7000; readTimeout = 7000; requestMethod = "GET"
        }
        if (con.responseCode != 200) { con.disconnect(); return null }
        val text = con.inputStream.bufferedReader().use { it.readText() }
        con.disconnect()
        text
    } catch (e: Exception) { null }
}

private fun parseIso8601ToUnix(s: String?): Long {
    if (s.isNullOrBlank()) return 0L
    return try {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        sdf.parse(s)?.time?.div(1000) ?: 0L
    } catch (e: Exception) { 0L }
}

/** 금속 4종 + USD→KRW 환율을 한 번에 조회. 최소 1개 금속이라도 성공하면 결과 반환. */
private fun fetchAll(): AllData? {
    val metals = HashMap<String, MetalPrice>()
    METALS.forEach { mt ->
        val json = httpGet("https://api.gold-api.com/price/${mt.symbol}")
        if (json != null) {
            try {
                val o = JSONObject(json)
                val price = o.optDouble("price", 0.0)
                if (price > 0) {
                    metals[mt.symbol] = MetalPrice(price, parseIso8601ToUnix(o.optString("updatedAt")))
                }
            } catch (e: Exception) { /* skip */ }
        }
    }
    if (metals.isEmpty()) return null

    // USD→KRW
    var usdKrw = FALLBACK_KRW
    httpGet("https://open.er-api.com/v6/latest/USD")?.let { fx ->
        try {
            val o = JSONObject(fx)
            if (o.optString("result") == "success") {
                usdKrw = o.getJSONObject("rates").optDouble("KRW", FALLBACK_KRW)
            }
        } catch (e: Exception) { /* keep fallback */ }
    }
    return AllData(metals, usdKrw)
}
