package com.alisadeghi.tradingpro

import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class IndicatorSettings(
    val showTrailBuy: Boolean = true,
    val showTrailSell: Boolean = true,
    val aBuy: Double = 1.0,
    val cBuy: Int = 10,
    val aSell: Double = 1.0,
    val cSell: Int = 10,
    val linReg: Boolean = true,
    val linregLength: Int = 11,
    val signalLength: Int = 11,
    val smaSignal: Boolean = false,
    val showZones: Boolean = true,
    val longevityLength: Int = 20,
    val showSR: Boolean = true,
    val showDashboard: Boolean = true,
    val macdFast: Int = 12,
    val macdSlow: Int = 26,
    val macdSignal: Int = 9,
    val stochLength: Int = 14,
    val rsiLength: Int = 14
) {
    fun toJson(): String = JSONObject().apply {
        put("showTrailBuy", showTrailBuy)
        put("showTrailSell", showTrailSell)
        put("aBuy", aBuy)
        put("cBuy", cBuy)
        put("aSell", aSell)
        put("cSell", cSell)
        put("linReg", linReg)
        put("linregLength", linregLength)
        put("signalLength", signalLength)
        put("smaSignal", smaSignal)
        put("showZones", showZones)
        put("longevityLength", longevityLength)
        put("showSR", showSR)
        put("showDashboard", showDashboard)
        put("macdFast", macdFast)
        put("macdSlow", macdSlow)
        put("macdSignal", macdSignal)
        put("stochLength", stochLength)
        put("rsiLength", rsiLength)
    }.toString()

    companion object {
        fun fromJson(s: String): IndicatorSettings {
            if (s.isBlank()) return IndicatorSettings()
            return runCatching {
                val o = JSONObject(s)
                IndicatorSettings(
                    showTrailBuy = o.optBoolean("showTrailBuy", true),
                    showTrailSell = o.optBoolean("showTrailSell", true),
                    aBuy = o.optDouble("aBuy", 1.0),
                    cBuy = o.optInt("cBuy", 10),
                    aSell = o.optDouble("aSell", 1.0),
                    cSell = o.optInt("cSell", 10),
                    linReg = o.optBoolean("linReg", true),
                    linregLength = o.optInt("linregLength", 11),
                    signalLength = o.optInt("signalLength", 11),
                    smaSignal = o.optBoolean("smaSignal", false),
                    showZones = o.optBoolean("showZones", true),
                    longevityLength = o.optInt("longevityLength", 20),
                    showSR = o.optBoolean("showSR", true),
                    showDashboard = o.optBoolean("showDashboard", true),
                    macdFast = o.optInt("macdFast", 12),
                    macdSlow = o.optInt("macdSlow", 26),
                    macdSignal = o.optInt("macdSignal", 9),
                    stochLength = o.optInt("stochLength", 14),
                    rsiLength = o.optInt("rsiLength", 14)
                )
            }.getOrDefault(IndicatorSettings())
        }
    }
}

data class IndicatorResult(
    val candles: List<MarketCandle>,
    val linregCandles: List<MarketCandle?>,
    val signalLine: DoubleArray,
    val buyTrail: DoubleArray,
    val sellTrail: DoubleArray,
    val buyMarkers: List<Int>,
    val sellMarkers: List<Int>,
    val zonesUpper: List<Triple<Int, Double, Double>>,
    val zonesLower: List<Triple<Int, Double, Double>>,
    val srLevels: List<Pair<String, Double>>,
    val position: Int,
    val dashboard: String
) {
    fun isBuyOnLastBar(): Boolean = buyMarkers.lastOrNull() == candles.lastIndex
    fun isSellOnLastBar(): Boolean = sellMarkers.lastOrNull() == candles.lastIndex
}

object IndicatorEngine {

    fun guessDigits(price: Double): Int = when {
        price >= 1000 -> 2
        price >= 100 -> 3
        price >= 10 -> 4
        price >= 1 -> 5
        else -> 6
    }

    fun compute(candles: List<MarketCandle>, settings: IndicatorSettings): IndicatorResult {
        val n = candles.size
        val closes = DoubleArray(n) { candles[it].close }
        val highs = DoubleArray(n) { candles[it].high }
        val lows = DoubleArray(n) { candles[it].low }

        val len = max(2, settings.linregLength)
        val linregCandles = MutableList<MarketCandle?>(n) { null }
        for (i in (len - 1) until n) {
            val start = i - len + 1
            val slope = linearSlope(closes, start, len)
            val intercept = closes[i] - slope * i
            fun lrVal(index: Int): Double = intercept + slope * index

            val o = lrVal(i - 1).coerceIn(lows[i - 1] * 0.999, highs[i - 1] * 1.001)
            val cl = lrVal(i).coerceIn(lows[i] * 0.999, highs[i] * 1.001)
            val h = max(o, cl) + abs(slope) * 0.2
            val l = min(o, cl) - abs(slope) * 0.2
            linregCandles[i] = MarketCandle(
                time = candles[i].time,
                open = o,
                high = max(h, highs[i]),
                low = min(l, lows[i]),
                close = cl,
                volume = candles[i].volume,
                isOpen = false
            )
        }

        val lrClose = DoubleArray(n) { linregCandles[it]?.close ?: closes[it] }
        val sigLen = max(2, settings.signalLength)
        val signalLine = if (settings.smaSignal) sma(lrClose, sigLen) else ema(lrClose, sigLen)

        val atrBuy = atr(highs, lows, closes, max(1, settings.cBuy))
        val atrSell = atr(highs, lows, closes, max(1, settings.cSell))

        val buyTrail = DoubleArray(n) { Double.NaN }
        val sellTrail = DoubleArray(n) { Double.NaN }
        val buyMarkers = mutableListOf<Int>()
        val sellMarkers = mutableListOf<Int>()
        var pos = 0

        if (n > 0) {
            var stopBuy = closes[0] - atrBuy[0] * settings.aBuy
            var stopSell = closes[0] + atrSell[0] * settings.aSell
            for (i in 1 until n) {
                val prevClose = closes[i - 1]
                val cl = closes[i]

                stopBuy = max(stopBuy, cl - atrBuy[i] * settings.aBuy)
                stopSell = min(stopSell, cl + atrSell[i] * settings.aSell)

                buyTrail[i] = stopBuy
                sellTrail[i] = stopSell

                if (prevClose > stopSell && cl > stopSell && pos != 1) {
                    pos = 1
                    buyMarkers.add(i)
                }
                if (prevClose < stopBuy && cl < stopBuy && pos != -1) {
                    pos = -1
                    sellMarkers.add(i)
                }
            }
        }

        val zonesUpper = mutableListOf<Triple<Int, Double, Double>>()
        val zonesLower = mutableListOf<Triple<Int, Double, Double>>()
        val zLen = max(3, settings.longevityLength)
        for (i in zLen until n step zLen) {
            val sliceH = (i - zLen until i).map { highs[it] }
            val sliceL = (i - zLen until i).map { lows[it] }
            val h = sliceH.maxOrNull() ?: highs[i]
            val l = sliceL.minOrNull() ?: lows[i]
            val mid = (h + l) / 2.0
            zonesUpper.add(Triple(i, h, mid))
            zonesLower.add(Triple(i, mid, l))
        }

        val sr = mutableListOf<Pair<String, Double>>()
        if (n > 10) {
            val lookback = min(50, n)
            val recent = candles.takeLast(lookback)
            val hi = recent.maxOf { it.high }
            val lo = recent.minOf { it.low }
            val mid = (hi + lo) / 2.0
            sr.add("R1" to hi)
            sr.add("MID" to mid)
            sr.add("S1" to lo)
        }

        val rsiVal = rsi(closes, max(2, settings.rsiLength)).lastOrNull() ?: Double.NaN
        val stochVal = stoch(highs, lows, closes, max(2, settings.stochLength)).lastOrNull() ?: Double.NaN
        val macdFastLine = ema(closes, max(2, settings.macdFast))
        val macdSlowLine = ema(closes, max(3, settings.macdSlow))
        val macd = DoubleArray(n) { macdFastLine[it] - macdSlowLine[it] }
        val macdSig = ema(macd, max(2, settings.macdSignal))
        val macdHist = if (n > 0) macd[n - 1] - macdSig[n - 1] else Double.NaN

        val dashboard = buildString {
            append("RSI: ").append(fmt(rsiVal)).append("  ")
            append("Stoch: ").append(fmt(stochVal)).append("\n")
            append("MACD Hist: ").append(fmt(macdHist)).append("\n")
            append("Position: ").append(
                when (pos) {
                    1 -> "LONG ▲"
                    -1 -> "SHORT ▼"
                    else -> "FLAT"
                }
            )
        }

        return IndicatorResult(
            candles = candles,
            linregCandles = linregCandles,
            signalLine = signalLine,
            buyTrail = buyTrail,
            sellTrail = sellTrail,
            buyMarkers = buyMarkers,
            sellMarkers = sellMarkers,
            zonesUpper = zonesUpper,
            zonesLower = zonesLower,
            srLevels = sr,
            position = pos,
            dashboard = dashboard
        )
    }

    private fun fmt(v: Double): String =
        if (!v.isFinite()) "—" else String.format(Locale.US, "%.2f", v)

    private fun linearSlope(arr: DoubleArray, start: Int, len: Int): Double {
        var sumX = 0.0
        var sumY = 0.0
        var sumXY = 0.0
        var sumXX = 0.0
        for (i in 0 until len) {
            val x = i.toDouble()
            val y = arr[start + i]
            sumX += x
            sumY += y
            sumXY += x * y
            sumXX += x * x
        }
        val denom = len * sumXX - sumX * sumX
        if (abs(denom) < 1e-12) return 0.0
        return (len * sumXY - sumX * sumY) / denom
    }

    private fun sma(src: DoubleArray, len: Int): DoubleArray {
        val out = DoubleArray(src.size) { Double.NaN }
        var sum = 0.0
        for (i in src.indices) {
            sum += src[i]
            if (i >= len) sum -= src[i - len]
            if (i >= len - 1) out[i] = sum / len
        }
        return out
    }

    private fun ema(src: DoubleArray, len: Int): DoubleArray {
        val out = DoubleArray(src.size) { Double.NaN }
        if (src.isEmpty()) return out
        val k = 2.0 / (len + 1.0)
        var prev = src[0]
        out[0] = prev
        for (i in 1 until src.size) {
            prev = src[i] * k + prev * (1 - k)
            out[i] = prev
        }
        return out
    }

    private fun atr(highs: DoubleArray, lows: DoubleArray, closes: DoubleArray, len: Int): DoubleArray {
        val n = highs.size
        val tr = DoubleArray(n)
        for (i in 0 until n) {
            tr[i] = if (i == 0) highs[i] - lows[i] else max(
                highs[i] - lows[i],
                max(abs(highs[i] - closes[i - 1]), abs(lows[i] - closes[i - 1]))
            )
        }
        return ema(tr, len)
    }

    private fun rsi(closes: DoubleArray, len: Int): DoubleArray {
        val n = closes.size
        val out = DoubleArray(n) { Double.NaN }
        if (n <= len) return out
        var gain = 0.0
        var loss = 0.0
        for (i in 1..len) {
            val d = closes[i] - closes[i - 1]
            if (d >= 0) gain += d else loss -= d
        }
        var avgGain = gain / len
        var avgLoss = loss / len
        out[len] = if (avgLoss == 0.0) 100.0 else 100.0 - (100.0 / (1.0 + avgGain / avgLoss))
        for (i in (len + 1) until n) {
            val d = closes[i] - closes[i - 1]
            val g = if (d > 0) d else 0.0
            val l = if (d < 0) -d else 0.0
            avgGain = (avgGain * (len - 1) + g) / len
            avgLoss = (avgLoss * (len - 1) + l) / len
            out[i] = if (avgLoss == 0.0) 100.0 else 100.0 - (100.0 / (1.0 + avgGain / avgLoss))
        }
        return out
    }

    private fun stoch(highs: DoubleArray, lows: DoubleArray, closes: DoubleArray, len: Int): DoubleArray {
        val n = closes.size
        val out = DoubleArray(n) { Double.NaN }
        for (i in (len - 1) until n) {
            val hh = (i - len + 1..i).maxOf { highs[it] }
            val ll = (i - len + 1..i).minOf { lows[it] }
            out[i] = if (abs(hh - ll) < 1e-12) 50.0 else (closes[i] - ll) / (hh - ll) * 100.0
        }
        return out
    }
}
