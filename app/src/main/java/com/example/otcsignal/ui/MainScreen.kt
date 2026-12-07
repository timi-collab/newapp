package com.example.otcsignal.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.otcsignal.TradingViewModel
import com.example.otcsignal.data.AppSettings
import com.example.otcsignal.data.Decision
import com.example.otcsignal.data.FeedSource
import kotlin.math.roundToInt

private val BuyGreen = Color(0xFF00C853)
private val SellRed = Color(0xFFD50000)
private val ScanGray = Color(0xFF2C2C2E)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: TradingViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var showSettings by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Column {
                        Text("EUR/USD OTC", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            text = ui.price?.let { "%.5f".format(it) } ?: "--",
                            fontSize = 14.sp,
                            color = Color(0xFFB0B0B5)
                        )
                    }
                },
                actions = {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = ScanGray,
                        modifier = Modifier.padding(end = 4.dp)
                    ) {
                        Text(
                            "Horizon: ${settings.horizonSec}s",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            fontSize = 12.sp
                        )
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.Center
        ) {
            SignalButton(
                decision = ui.signal.decision,
                bestVotes = maxOf(ui.signal.buyVotes, ui.signal.sellVotes),
                lockMs = ui.lockRemainingMs
            )
            Text(
                text = ui.status,
                color = Color(0xFF6E6E73),
                fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp)
            )
        }
    }

    if (showSettings) {
        ModalBottomSheet(onDismissRequest = { showSettings = false }) {
            SettingsSheet(
                settings = settings,
                onHorizon = vm::setHorizon,
                onSource = vm::setSource,
                onUrl = vm::setWsUrl,
                onKey = vm::setApiKey
            )
        }
    }
}

@Composable
private fun SignalButton(decision: Decision, bestVotes: Int, lockMs: Long) {
    val target = when (decision) {
        Decision.BUY -> BuyGreen
        Decision.SELL -> SellRed
        Decision.SCANNING -> ScanGray
    }
    val color by animateColorAsState(target, animationSpec = tween(400), label = "buttonColor")
    val transition = rememberInfiniteTransition(label = "pulse")
    val pulse by transition.animateFloat(
        initialValue = 1f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulseScale"
    )
    val scale = if (decision == Decision.SCANNING) 1f else pulse
    val label = when (decision) {
        Decision.BUY -> "BUY"
        Decision.SELL -> "SELL"
        Decision.SCANNING -> "SCANNING"
    }
    Box(
        modifier = Modifier.size(240.dp).scale(scale).clip(CircleShape).background(color),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            val sub = if (decision == Decision.SCANNING) "$bestVotes/10 agree"
            else "%.1fs".format(lockMs / 1000.0)
            Text(sub, color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
        }
    }
}

@Composable
private fun SettingsSheet(
    settings: AppSettings,
    onHorizon: (Int) -> Unit,
    onSource: (FeedSource) -> Unit,
    onUrl: (String) -> Unit,
    onKey: (String) -> Unit
) {
    var url by remember { mutableStateOf(settings.wsUrl) }
    var key by remember { mutableStateOf(settings.apiKey) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Settings", fontSize = 20.sp, fontWeight = FontWeight.Bold)

        Text("Prediction horizon: ${settings.horizonSec}s")
        Slider(
            value = settings.horizonSec.toFloat(),
            onValueChange = { onHorizon(it.roundToInt()) },
            valueRange = 5f..10f,
            steps = 4
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (s in 5..10) Text("${s}s", fontSize = 12.sp, color = Color(0xFF8E8E93))
        }

        Text("Data source")
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = settings.source == FeedSource.SIMULATED,
                onClick = { onSource(FeedSource.SIMULATED) }
            )
            Text("Simulated OTC Feed")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = settings.source == FeedSource.LIVE,
                onClick = { onSource(FeedSource.LIVE) }
            )
            Text("Live WebSocket Feed")
        }
        if (settings.source == FeedSource.LIVE) {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it; onUrl(it) },
                label = { Text("WebSocket URL (wss://…)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = key,
                onValueChange = { key = it; onKey(it) },
                label = { Text("API key (optional)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
