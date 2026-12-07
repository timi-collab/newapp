package com.example.otcsignal.engine

import com.example.otcsignal.data.Tick
import com.example.otcsignal.data.Vote
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A non-repainting price-action evaluator. It only looks at ticks that already exist
 * (never at future data) and returns a discrete vote for the next [horizonSec] seconds.
 */
interface PriceActionAlgorithm {
    val name: String
    fun evaluate(ticks: List<Tick>, horizonSec: Int): Vote
}

internal object Ind {
    fun mids(ticks: List<Tick>): DoubleArray = DoubleArray(ticks.size) { ticks[it].mid }

    fun ema(x: DoubleArray, period: Int): DoubleArray {
        val out = DoubleArray(x.size)
        if (x.isEmpty()) return out
        val k = 2.0 / (period + 1)
        out[0] = x[0]
        for (i in 1 until x.size) out[i] = x[i] * k + out[i - 1] * (1 - k)
        return out
    }

    /** Mean over [from, to). */
    fun mean(x: DoubleArray, from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += x[i]
        return s / (to - from)
    }

    /** Population standard deviation over [from, to). */
    fun sd(x: DoubleArray, from: Int, to: Int): Double {
        val m = mean(x, from, to)
        var s = 0.0
        for (i in from until to) s += (x[i] - m) * (x[i] - m)
        return sqrt(s / (to - from))
    }

    /** Standard deviation of tick-to-tick changes over the whole array. */
    fun diffSd(x: DoubleArray): Double {
        if (x.size < 3) return 0.0
        val d = DoubleArray(x.size - 1) { x[it + 1] - x[it] }
        return sd(d, 0, d.size)
    }

    fun ticksPerSec(ticks: List<Tick>): Double {
        val last = ticks.last().ts
        val n = ticks.count { last - it.ts <= 5000 }
        return max(1.0, n / 5.0)
    }

    /** Look-back length in ticks: about half the horizon, clamped to a sane range. */
    fun lookback(ticks: List<Tick>, horizonSec: Int): Int =
        (ticksPerSec(ticks) * horizonSec * 0.5).toInt().coerceIn(8, 60)

    fun vote(buy: Boolean, sell: Boolean): Vote = when {
        buy && !sell -> Vote.BUY
        sell && !buy -> Vote.SELL
        else -> Vote.NEUTRAL
    }

    /** Wilder RSI aligned with the input; early values are 50. */
    fun rsi(p: DoubleArray, period: Int): DoubleArray {
        val out = DoubleArray(p.size) { 50.0 }
        if (p.size <= period) return out
        var gain = 0.0
        var loss = 0.0
        for (i in 1..period) {
            val d = p[i] - p[i - 1]
            if (d > 0) gain += d else loss -= d
        }
        gain /= period
        loss /= period
        out[period] = if (loss == 0.0) 100.0 else 100.0 - 100.0 / (1.0 + gain / loss)
        for (i in period + 1 until p.size) {
            val d = p[i] - p[i - 1]
            val g = if (d > 0) d else 0.0
            val l = if (d < 0) -d else 0.0
            gain = (gain * (period - 1) + g) / period
            loss = (loss * (period - 1) + l) / period
            out[i] = if (loss == 0.0) 100.0 else 100.0 - 100.0 / (1.0 + gain / loss)
        }
        return out
    }
}

/** 1. Fast (3) vs slow (9) tick EMA: crossover/gap plus slope of both. */
class MicroTrendEma : PriceActionAlgorithm {
    override val name = "Micro-Trend EMA Crossover"
    override fun evaluate(ticks: List<Tick>, horizonSec: Int): Vote {
        if (ticks.size < 30) return Vote.NEUTRAL
        val p = Ind.mids(ticks.takeLast(60))
        val f = Ind.ema(p, 3)
        val s = Ind.ema(p, 9)
        val n = p.size
        val gap = f[n - 1] - s[n - 1]
        val minGap = ticks.last().spread * 0.25
        val fSlope = f[n - 1] - f[n - 2]
        val sSlope = s[n - 1] - s[n - 2]
        return Ind.vote(
            gap > minGap && fSlope > 0 && sSlope > 0,
            gap < -minGap && fSlope < 0 && sSlope < 0
        )
    }
}

/** 2. Net displacement over N ticks compared with its random-walk expectation (z-score >= 1). */
class TickMomentumRoc : PriceActionAlgorithm {
    override val name = "Tick Momentum / ROC"
    override fun evaluate(ticks: List<Tick>, horizonSec: Int): Vote {
        val n = Ind.lookback(ticks, horizonSec)
        if (ticks.size < n + 20) return Vote.NEUTRAL
        val p = Ind.mids(ticks.takeLast(max(n + 1, 60)))
        val sigma = Ind.diffSd(p)
        if (sigma <= 0.0) return Vote.NEUTRAL
        val last = p.size - 1
        val disp = p[last] - p[last - n]
        val half = p[last] - p[last - n / 2]
        val thr = sigma * sqrt(n.toDouble())
        return Ind.vote(disp > thr && half > 0, disp < -thr && half < 0)
    }
}

/** 3. Tick-rule order flow: signed volume and uptick/downtick frequency imbalance. */
class OrderFlowImbalance : PriceActionAlgorithm {
    override val name = "Order-Flow Imbalance"
    override fun evaluate(ticks: List<Tick>, horizonSec: Int): Vote {
        val n = Ind.lookback(ticks, horizonSec)
        if (ticks.size < n + 2) return Vote.NEUTRAL
        var prevSign = 0
        var upVol = 0.0
        var dnVol = 0.0
        var upCnt = 0
        var dnCnt = 0
        for (i in ticks.size - n until ticks.size) {
            val d = ticks[i].mid - ticks[i - 1].mid
            val sign = when {
                d > 0 -> 1
                d < 0 -> -1
                else -> prevSign
            }
            prevSign = sign
            if (sign > 0) { upVol += ticks[i].volume; upCnt++ }
            else if (sign < 0) { dnVol += ticks[i].volume; dnCnt++ }
        }
        val totVol = upVol + dnVol
        val totCnt = upCnt + dnCnt
        if (totVol <= 0.0 || totCnt == 0) return Vote.NEUTRAL
        val volImb = (upVol - dnVol) / totVol
        val cntImb = (upCnt - dnCnt).toDouble() / totCnt
        return Ind.vote(volImb > 0.3 && cntImb > 0.25, volImb < -0.3 && cntImb < -0.25)
    }
}

/** 4. Break of the high/low channel of the prior window (last 2 ticks excluded). */
class MicroBreakout : PriceActionAlgorithm {
    override val name = "Micro S/R Breakout"
    override fun evaluate(ticks: List<Tick>, horizonSec: Int): Vote {
        val w = 2 * Ind.lookback(ticks, horizonSec)
        if (ticks.size < w + 4) return Vote.NEUTRAL
        val p = Ind.mids(ticks.takeLast(w + 3))
        val last = p.size - 1
        var hi = Double.NEGATIVE_INFINITY
        var lo = Double.POSITIVE_INFINITY
        for (i in 0 until last - 1) {
            hi = max(hi, p[i])
            lo = min(lo, p[i])
        }
        return Ind.vote(p[last] > hi, p[last] < lo)
    }
}

/** 5. Price piercing the 2-SD bands that were formed in the window ending 3 ticks ago. */
class BollingerBreakout : PriceActionAlgorithm {
    override val name = "Bollinger Squeeze/Expansion"
    override fun evaluate(ticks: List<Tick>, horizonSec: Int): Vote {
        val period = 20
        if (ticks.size < period + 6) return Vote.NEUTRAL
        val p = Ind.mids(ticks.takeLast(period + 6))
        val end = p.size - 3
        val start = end - period
        val mean = Ind.mean(p, start, end)
        val sd = Ind.sd(p, start, end)
        if (sd <= 0.0) return Vote.NEUTRAL
        val last = p[p.size - 1]
        return Ind.vote(last > mean + 2 * sd, last < mean - 2 * sd)
    }
}

/** 6. Fast 7-period RSI: continuation above 55 / below 45, divergence and extreme snap-back. */
class RsiMicroDivergence : PriceActionAlgorithm {
    override val name = "RSI Micro-Divergence"
    override fun evaluate(ticks: List<Tick>, horizonSec: Int): Vote {
        if (ticks.size < 30) return Vote.NEUTRAL
        val p = Ind.mids(ticks.takeLast(40))
        val r = Ind.rsi(p, 7)
        val n = p.size
        val cur = r[n - 1]
        val w0 = n - 15
        var hiIdx = w0
        var loIdx = w0
        for (i in w0 until n - 3) {
            if (p[i] >= p[hiIdx]) hiIdx = i
            if (p[i] <= p[loIdx]) loIdx = i
        }
        val bearishDiv = p[n - 1] > p[hiIdx] && cur < r[hiIdx] - 3
        val bullishDiv = p[n - 1] < p[loIdx] && cur > r[loIdx] + 3
        if (bearishDiv) return Vote.SELL
        if (bullishDiv) return Vote.BUY
        val fallingTwice = p[n - 1] < p[n - 2] && p[n - 2] < p[n - 3]
        val risingTwice = p[n - 1] > p[n - 2] && p[n - 2] > p[n - 3]
        if (cur >= 90 && fallingTwice) return Vote.SELL   // overbought snap-back
        if (cur <= 10 && risingTwice) return Vote.BUY     // oversold snap-back
        return when {
            cur >= 55 -> Vote.BUY
            cur <= 45 -> Vote.SELL
            else -> Vote.NEUTRAL
        }
    }
}

/** 7. 1-second micro-candles: engulfing, pin bar, continuation pair and three-tick thrust. */
class CandlestickMicroPattern : PriceActionAlgorithm {
    override val name = "Candlestick Micro-Patterns"

    private data class Candle(val o: Double, val h: Double, val l: Double, val c: Double) {
        val body get() = abs(c - o)
        val range get() = h - l
        val bull get() = c > o
        val bear get() = c < o
    }

    private fun candles(ticks: List<Tick>): List<Candle> {
        val out = ArrayList<Candle>()
        var bucket = Long.MIN_VALUE
        var o = 0.0; var h = 0.0; var l = 0.0; var c = 0.0
        for (t in ticks) {
            val b = t.ts / 1000
            val m = t.mid
            if (b != bucket) {
                if (bucket != Long.MIN_VALUE) out.add(Candle(o, h, l, c))
                bucket = b; o = m; h = m; l = m; c = m
            } else {
                h = max(h, m); l = min(l, m); c = m
            }
        }
        // the final, still-forming candle is intentionally not added (non-repainting)
        return out
    }

    override fun evaluate(ticks: List<Tick>, horizonSec: Int): Vote {
        if (ticks.size < 30) return Vote.NEUTRAL
        val recent = ticks.takeLast(60)
        val cs = candles(recent)
        var buy = 0
        var sell = 0
        if (cs.size >= 2) {
            val a = cs[cs.size - 2]
            val b = cs[cs.size - 1]
            if (a.bear && b.bull && b.o <= a.c && b.c >= a.o) buy++          // bullish engulfing
            if (a.bull && b.bear && b.o >= a.c && b.c <= a.o) sell++         // bearish engulfing
            if (a.bull && b.bull && b.c > a.c) buy++                         // bullish continuation
            if (a.bear && b.bear && b.c < a.c) sell++                        // bearish continuation
        }
        if (cs.isNotEmpty()) {
            val k = cs.last()
            if (k.range > 0) {
                val upperWick = k.h - max(k.o, k.c)
                val lowerWick = min(k.o, k.c) - k.l
                if (k.body <= 0.35 * k.range && lowerWick >= 2 * k.body && lowerWick >= 0.6 * k.range) buy++
                if (k.body <= 0.35 * k.range && upperWick >= 2 * k.body && upperWick >= 0.6 * k.range) sell++
            }
        }
        val m = recent.size
        val d1 = recent[m - 1].mid - recent[m - 2].mid
        val d2 = recent[m - 2].mid - recent[m - 3].mid
        val d3 = recent[m - 3].mid - recent[m - 4].mid
        val spread = recent.last().spread
        if (d1 > 0 && d2 > 0 && d3 > 0 && d1 + d2 + d3 >= spread) buy++     // three-tick thrust
        if (d1 < 0 && d2 < 0 && d3 < 0 && d1 + d2 + d3 <= -spread) sell++
        return Ind.vote(buy > sell && buy >= 1, sell > buy && sell >= 1)
    }
}

/** 8. Position and slope against the rolling tick-volume-weighted average price. */
class VwapDeviation : PriceActionAlgorithm {
    override val name = "VWAP Deviation"

    private fun vwap(seg: List<Tick>): Double {
        var pv = 0.0
        var v = 0.0
        for (t in seg) { pv += t.mid * t.volume; v += t.volume }
        return if (v > 0) pv / v else seg.last().mid
    }

    override fun evaluate(ticks: List<Tick>, horizonSec: Int): Vote {
        if (ticks.size < 40) return Vote.NEUTRAL
        val seg = ticks.takeLast(80)
        val p = Ind.mids(seg)
        val sd = Ind.sd(p, 0, p.size)
        if (sd <= 0.0) return Vote.NEUTRAL
        val cur = vwap(seg)
        val prev = vwap(seg.dropLast(10))
        val z = (seg.last().mid - cur) / sd
        val slope = cur - prev
        if (z > 3.0) return Vote.SELL    // stretched far above VWAP: reversion
        if (z < -3.0) return Vote.BUY
        return Ind.vote(z > 0.4 && slope > 0, z < -0.4 && slope < 0)
    }
}

/** 9. MACD (6/13/5) on ticks: histogram sign with non-decelerating MACD line. */
class MacdImpulse : PriceActionAlgorithm {
    override val name = "MACD Micro-Histogram"
    override fun evaluate(ticks: List<Tick>, horizonSec: Int): Vote {
        if (ticks.size < 40) return Vote.NEUTRAL
        val p = Ind.mids(ticks.takeLast(80))
        val fast = Ind.ema(p, 6)
        val slow = Ind.ema(p, 13)
        val macd = DoubleArray(p.size) { fast[it] - slow[it] }
        val signal = Ind.ema(macd, 5)
        val n = p.size
        val h1 = macd[n - 1] - signal[n - 1]
        val h2 = macd[n - 2] - signal[n - 2]
        val accelUp = macd[n - 1] >= macd[n - 2]
        val accelDn = macd[n - 1] <= macd[n - 2]
        return Ind.vote(
            macd[n - 1] > 0 && h1 > 0 && accelUp && h1 >= h2 * 0.5,
            macd[n - 1] < 0 && h1 < 0 && accelDn && h1 <= h2 * 0.5
        )
    }
}

/** 10. Swing structure: consecutive higher highs/higher lows (buy) or lower highs/lower lows (sell). */
class SwingStructure : PriceActionAlgorithm {
    override val name = "HH/HL - LH/LL Structure"
    override fun evaluate(ticks: List<Tick>, horizonSec: Int): Vote {
        if (ticks.size < 40) return Vote.NEUTRAL
        val raw = Ind.mids(ticks.takeLast(90))
        val sm = Ind.ema(raw, 3)
        val highs = ArrayList<Double>()
        val lows = ArrayList<Double>()
        // 2-bar fractals; the last two points can't be confirmed yet, so they're skipped
        for (i in 2 until sm.size - 2) {
            val v = sm[i]
            if (v > sm[i - 1] && v > sm[i - 2] && v > sm[i + 1] && v > sm[i + 2]) highs.add(v)
            if (v < sm[i - 1] && v < sm[i - 2] && v < sm[i + 1] && v < sm[i + 2]) lows.add(v)
        }
        if (highs.size < 2 || lows.size < 2) return Vote.NEUTRAL
        val last = sm.last()
        val hh = highs.last() > highs[highs.size - 2] || last > highs.last()
        val hl = lows.last() > lows[lows.size - 2]
        val lh = highs.last() < highs[highs.size - 2]
        val ll = lows.last() < lows[lows.size - 2] || last < lows.last()
        return Ind.vote(hh && hl, lh && ll)
    }
}

fun defaultAlgorithms(): List<PriceActionAlgorithm> = listOf(
    MicroTrendEma(), TickMomentumRoc(), OrderFlowImbalance(), MicroBreakout(),
    BollingerBreakout(), RsiMicroDivergence(), CandlestickMicroPattern(),
    VwapDeviation(), MacdImpulse(), SwingStructure()
)
