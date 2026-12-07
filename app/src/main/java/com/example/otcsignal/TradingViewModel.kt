package com.example.otcsignal

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.otcsignal.data.AppSettings
import com.example.otcsignal.data.Decision
import com.example.otcsignal.data.FeedSource
import com.example.otcsignal.data.MarketDataRepository
import com.example.otcsignal.data.SettingsRepository
import com.example.otcsignal.data.SimulatedOtcDataSource
import com.example.otcsignal.data.Tick
import com.example.otcsignal.data.TickBuffer
import com.example.otcsignal.data.TradeSignal
import com.example.otcsignal.data.WebSocketOtcDataSource
import com.example.otcsignal.engine.SignalEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiState(
    val price: Double? = null,
    val signal: TradeSignal = TradeSignal.scanning(),
    val lockRemainingMs: Long = 0L,
    val status: String = "Connecting…"
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class TradingViewModel(app: Application) : AndroidViewModel(app) {

    private val settingsRepo = SettingsRepository(app)
    private val buffer = TickBuffer(400)
    private val engine = SignalEngine()

    val settings: StateFlow<AppSettings> =
        settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    @Volatile
    private var lockUntil = 0L

    init {
        // Feed: restarts whenever the source / endpoint / key changes.
        viewModelScope.launch {
            settingsRepo.settings
                .debounce(500)
                .distinctUntilChanged { a, b ->
                    a.source == b.source && a.wsUrl == b.wsUrl && a.apiKey == b.apiKey
                }
                .flatMapLatest { s ->
                    buffer.clear()
                    lockUntil = 0L
                    _ui.update { UiState(status = statusFor(s)) }
                    repositoryFor(s).stream()
                        .retryWhen { cause, _ ->
                            _ui.update { it.copy(status = "Feed error: ${cause.message ?: "unknown"} – retrying") }
                            delay(2000)
                            true
                        }
                }
                .conflate()
                .collect { tick -> onTick(tick) }
        }

        // Lock countdown / expiry, independent of tick arrival.
        viewModelScope.launch {
            while (true) {
                delay(100)
                val remaining = (lockUntil - System.currentTimeMillis()).coerceAtLeast(0L)
                _ui.update { cur ->
                    if (remaining == 0L && cur.lockRemainingMs == 0L) cur
                    else cur.copy(
                        lockRemainingMs = remaining,
                        signal = if (remaining == 0L && cur.signal.decision != Decision.SCANNING)
                            TradeSignal.scanning() else cur.signal
                    )
                }
            }
        }
    }

    private fun statusFor(s: AppSettings) =
        if (s.source == FeedSource.SIMULATED) "Simulated OTC feed" else "Live feed: connecting…"

    private fun repositoryFor(s: AppSettings): MarketDataRepository =
        if (s.source == FeedSource.SIMULATED) SimulatedOtcDataSource()
        else WebSocketOtcDataSource(s.wsUrl, s.apiKey)

    private suspend fun onTick(t: Tick) {
        buffer.push(t)
        val now = System.currentTimeMillis()
        val s = settings.value
        val liveStatus = if (s.source == FeedSource.SIMULATED) "Simulated OTC feed" else "Live feed"

        if (now < lockUntil) {   // cooldown: keep the fired signal, only refresh the price
            _ui.update { it.copy(price = t.mid, status = liveStatus) }
            return
        }
        val sig = engine.evaluate(buffer.snapshot(), s.horizonSec)
        if (sig.decision != Decision.SCANNING) {
            lockUntil = now + s.horizonSec * 1000L
        }
        _ui.update {
            it.copy(
                price = t.mid,
                signal = sig,
                lockRemainingMs = if (sig.decision != Decision.SCANNING) s.horizonSec * 1000L else 0L,
                status = liveStatus
            )
        }
    }

    fun setHorizon(v: Int) = viewModelScope.launch { settingsRepo.setHorizon(v) }
    fun setSource(s: FeedSource) = viewModelScope.launch { settingsRepo.setSource(s) }
    fun setWsUrl(v: String) = viewModelScope.launch { settingsRepo.setWsUrl(v) }
    fun setApiKey(v: String) = viewModelScope.launch { settingsRepo.setApiKey(v) }
}
