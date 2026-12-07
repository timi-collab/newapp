package com.example.otcsignal.data

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/** Source of EUR/USD ticks. Cold flow: collecting starts the feed, cancelling stops it. */
interface MarketDataRepository {
    fun stream(): Flow<Tick>
}

/**
 * Thread-safe rolling tick buffer. Writers synchronise on a lock; readers get an immutable
 * snapshot through [state].
 */
class TickBuffer(private val capacity: Int = 400) {
    private val lock = Any()
    private val queue = ArrayDeque<Tick>(capacity)
    private val _state = MutableStateFlow<List<Tick>>(emptyList())
    val state: StateFlow<List<Tick>> = _state.asStateFlow()

    fun push(t: Tick) = synchronized(lock) {
        if (queue.size >= capacity) queue.removeFirst()
        queue.addLast(t)
        _state.value = queue.toList()
    }

    fun clear() = synchronized(lock) {
        queue.clear()
        _state.value = emptyList()
    }

    fun snapshot(): List<Tick> = _state.value
}

/**
 * Built-in OTC tick simulator: geometric Brownian motion per tick,
 * S' = S * exp(mu - 0.5*s^2 + s*Z), with random micro-volatility bursts
 * (higher sigma and a short-lived directional drift) so trends actually appear.
 */
class SimulatedOtcDataSource(
    private val startPrice: Double = 1.08500,
    private val intervalMs: Long = 200L,
    private val seed: Long = System.nanoTime()
) : MarketDataRepository {

    override fun stream(): Flow<Tick> = flow {
        val rnd = Random(seed)
        var price = startPrice
        var burstLeft = 0
        var burstDir = 0.0
        val sigma = 0.000018      // per-tick relative volatility
        val halfSpread = 0.00004  // 0.8 pip total spread
        while (true) {
            if (burstLeft == 0 && rnd.nextDouble() < 0.015) {
                burstLeft = rnd.nextInt(10, 22)
                burstDir = if (rnd.nextBoolean()) 1.0 else -1.0
            }
            val inBurst = burstLeft > 0
            val s = if (inBurst) sigma * 2.0 else sigma
            val mu = if (inBurst) burstDir * 0.00005 else 0.0
            val z = gaussian(rnd)
            price *= exp(mu - 0.5 * s * s + s * z)
            if (inBurst) burstLeft--
            val vol = (1 + rnd.nextInt(5)) * (if (inBurst) 2.0 else 1.0)
            emit(Tick(System.currentTimeMillis(), price - halfSpread, price + halfSpread, vol))
            delay(intervalMs)
        }
    }.flowOn(Dispatchers.Default)

    private fun gaussian(r: Random): Double {
        val u1 = 1.0 - r.nextDouble()
        val u2 = r.nextDouble()
        return sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2)
    }
}

/**
 * Generic WebSocket tick source. Accepts JSON messages containing either bid/ask
 * ("bid"/"ask" or "b"/"a") or a single price ("price", "p", "mid", "rate", "last"),
 * with optional volume ("volume", "v", "size", "q"). Plain-number messages also work.
 * Adapt [parse] to your broker's exact payload format.
 */
class WebSocketOtcDataSource(
    private val url: String,
    private val apiKey: String
) : MarketDataRepository {

    override fun stream(): Flow<Tick> = callbackFlow {
        check(url.isNotBlank()) { "Enter a WebSocket URL in Settings" }
        val client = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build()
        val request = Request.Builder().url(url).apply {
            if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer $apiKey")
        }.build()
        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                parse(text)?.let { trySend(it) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                close(t)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                close(IllegalStateException("Socket closed ($code)"))
            }
        })
        awaitClose {
            ws.cancel()
            client.dispatcher.executorService.shutdown()
        }
    }

    private fun parse(text: String): Tick? = try {
        val now = System.currentTimeMillis()
        val trimmed = text.trim()
        val plain = trimmed.toDoubleOrNull()
        if (plain != null) {
            Tick(now, plain, plain, 1.0)
        } else {
            val o = JSONObject(trimmed)
            val bid = firstDouble(o, "bid", "b")
            val ask = firstDouble(o, "ask", "a")
            val vol = firstDouble(o, "volume", "v", "size", "q") ?: 1.0
            if (bid != null && ask != null) {
                Tick(now, bid, ask, vol)
            } else {
                val px = firstDouble(o, "price", "p", "mid", "rate", "last")
                if (px != null) Tick(now, px, px, vol) else null
            }
        }
    } catch (e: Exception) {
        null
    }

    private fun firstDouble(o: JSONObject, vararg keys: String): Double? {
        for (k in keys) {
            if (o.has(k) && !o.isNull(k)) {
                val d = o.optDouble(k, Double.NaN)
                if (!d.isNaN()) return d
            }
        }
        return null
    }
}
