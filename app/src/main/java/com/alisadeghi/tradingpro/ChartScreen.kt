package com.alisadeghi.tradingpro

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ChartScreen(symbol: SymbolInfo, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tf by remember { mutableStateOf("15m") }
    var candles by remember { mutableStateOf<List<MarketCandle>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<IndicatorResult?>(null) }
    var tapIdx by remember { mutableStateOf<Int?>(null) }
    var alertsOn by remember { mutableStateOf(Prefs.alertsEnabled) }
    var live by remember { mutableStateOf<BiquoteRepository.Quote?>(null) }
    val s = Prefs.indicator

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        alertsOn = granted
        Prefs.alertsEnabled = granted
        if (granted) {
            SignalNotifications.ensureChannels(context)
            AlertService.start(context)
        }
    }

    fun load() {
        scope.launch {
            error = ""
            runCatching { BiquoteRepository.ohlc(symbol.name, tf, 400) }
                .onSuccess {
                    candles = it
                    result = IndicatorEngine.compute(it.filter { c -> !c.isOpen }, s)
                    tapIdx = null
                }
                .onFailure { error = it.message ?: "خطا" }
        }
    }
    LaunchedEffect(symbol.name, tf) { load() }
    LaunchedEffect(symbol.name, tf) {
        while (true) {
            live = runCatching { BiquoteRepository.quote(symbol.name) }.getOrNull()
            delay(4000)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(10.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "‹ بازگشت", color = Blue, fontSize = 14.sp,
                modifier = Modifier.clickable { onBack() }.padding(4.dp)
            )
            Spacer(Modifier.weight(1f))
            Text(symbol.name, color = White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        val lv = live
        if (lv != null) {
            Text(
                "Bid " + Formats.price(lv.bid, symbol.digits) + "  |  Ask " + Formats.price(lv.ask, symbol.digits),
                color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp)
            )
        }

        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("1m", "5m", "15m", "30m", "1h", "4h", "1d").forEach { tfx ->
                Box(
                    Modifier
                        .clickable { tf = tfx }
                        .background(if (tfx == tf) Green.copy(alpha = 0.2f) else Panel2, MaterialTheme.shapes.small)
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) { Text(tfx, color = if (tfx == tf) Green else Muted, fontSize = 11.sp) }
            }
            Spacer(Modifier.weight(1f))
            Text("⟳", color = Muted, fontSize = 16.sp, modifier = Modifier.clickable { load() }.padding(4.dp))
        }

        val chartCandles = result?.candles ?: candles

        Box(
            Modifier
                .fillMaxWidth()
                .height(340.dp)
                .padding(top = 8.dp)
                .background(Panel, MaterialTheme.shapes.small)
        ) {
            if (candles.isEmpty()) {
                Text(
                    if (error.isNotEmpty()) "خطا: $error" else "در حال دریافت…",
                    color = Muted, modifier = Modifier.align(Alignment.Center)
                )
            } else {
                PriceChart(
                    candles = candles, result = result, settings = s, digits = symbol.digits,
                    showLinReg = true, showZones = s.showZones, showSR = s.showSR,
                    showTrails = s.showTrailBuy || s.showTrailSell, showMarkers = true,
                    onTap = { tapIdx = it }
                )
            }
        }

        val shown = tapIdx?.let { chartCandles.getOrNull(it) } ?: chartCandles.lastOrNull()
        if (shown != null) {
            val d = symbol.digits
            Text(
                "O " + Formats.price(shown.open, d) + "  H " + Formats.price(shown.high, d) +
                    "  L " + Formats.price(shown.low, d) + "  C " + Formats.price(shown.close, d),
                color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
            )
        }

        if (result != null) {
            val res = result!!
            Card(
                colors = CardDefaults.cardColors(containerColor = Panel),
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
            ) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val txt = when {
                            res.isBuyOnLastBar() -> "▲ سیگنال BUY روی آخرین کندل بسته"
                            res.isSellOnLastBar() -> "▼ سیگنال SELL روی آخرین کندل بسته"
                            res.position == 1 -> "وضعیت: LONG"
                            res.position == -1 -> "وضعیت: SHORT"
                            else -> "بدون پوزیشن"
                        }
                        Text(
                            txt, fontSize = 12.sp,
                            color = if (res.position == 1 || res.isBuyOnLastBar()) Green
                            else if (res.position == -1 || res.isSellOnLastBar()) Red else Muted
                        )
                        if (s.showDashboard) {
                            res.dashboard.split("\n").forEach { line ->
                                Text(line, color = Muted, fontSize = 10.sp, lineHeight = 14.sp)
                            }
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("هشدار", color = Muted, fontSize = 10.sp)
                        Switch(checked = alertsOn, onCheckedChange = { enabled ->
                            if (enabled && android.os.Build.VERSION.SDK_INT >= 33 &&
                                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                            ) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                alertsOn = enabled
                                Prefs.alertsEnabled = enabled
                                if (enabled) {
                                    SignalNotifications.ensureChannels(context)
                                    AlertService.start(context)
                                } else AlertService.stop(context)
                            }
                        })
                    }
                }
            }
        }
    }
}
