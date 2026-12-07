package com.example.otcsignal.engine

import com.example.otcsignal.data.AlgorithmVote
import com.example.otcsignal.data.Decision
import com.example.otcsignal.data.Tick
import com.example.otcsignal.data.TradeSignal
import com.example.otcsignal.data.Vote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Runs every algorithm concurrently on Dispatchers.Default and applies the consensus rule:
 * BUY / SELL only when at least [threshold] (default 9) of the algorithms agree.
 */
class SignalEngine(
    private val algorithms: List<PriceActionAlgorithm> = defaultAlgorithms(),
    private val threshold: Int = 9
) {
    suspend fun evaluate(ticks: List<Tick>, horizonSec: Int): TradeSignal = coroutineScope {
        val votes = algorithms.map { algo ->
            async(Dispatchers.Default) {
                val v = try {
                    algo.evaluate(ticks, horizonSec)
                } catch (e: Exception) {
                    Vote.NEUTRAL
                }
                AlgorithmVote(algo.name, v)
            }
        }.awaitAll()

        val buys = votes.count { it.vote == Vote.BUY }
        val sells = votes.count { it.vote == Vote.SELL }
        val decision = when {
            buys >= threshold -> Decision.BUY
            sells >= threshold -> Decision.SELL
            else -> Decision.SCANNING
        }
        TradeSignal(decision, buys, sells, votes, System.currentTimeMillis())
    }
}
