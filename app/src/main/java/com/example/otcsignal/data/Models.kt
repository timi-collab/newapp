package com.example.otcsignal.data

data class Tick(
    val ts: Long,        // epoch millis
    val bid: Double,
    val ask: Double,
    val volume: Double   // tick volume
) {
    val mid: Double get() = (bid + ask) / 2.0
    val spread: Double get() = ask - bid
}

enum class Vote { BUY, SELL, NEUTRAL }

enum class Decision { BUY, SELL, SCANNING }

data class AlgorithmVote(val name: String, val vote: Vote)

data class TradeSignal(
    val decision: Decision,
    val buyVotes: Int,
    val sellVotes: Int,
    val votes: List<AlgorithmVote>,
    val ts: Long
) {
    companion object {
        fun scanning() = TradeSignal(Decision.SCANNING, 0, 0, emptyList(), System.currentTimeMillis())
    }
}

enum class FeedSource { SIMULATED, LIVE }

data class AppSettings(
    val horizonSec: Int = 5,
    val source: FeedSource = FeedSource.SIMULATED,
    val wsUrl: String = "",
    val apiKey: String = ""
)
