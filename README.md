# OTC Signal (EUR/USD) – Android / Jetpack Compose

One big centre button: green BUY, red SELL, grey SCANNING. A signal fires only when
9 of the 10 price-action algorithms agree, then the result is locked for the chosen horizon (5–10 s).

## Build the APK with GitHub (no local setup)

1. Create an empty repository on GitHub.
2. Upload everything in this folder (keep the `.github` folder), or from a terminal:
   ```
   git init && git add . && git commit -m "OTC Signal"
   git branch -M main
   git remote add origin https://github.com/<you>/<repo>.git
   git push -u origin main
   ```
3. Open the **Actions** tab → **Build APK** → open the latest run.
4. Download the **otc-signal-debug-apk** artifact, unzip it, and install `app-debug.apk` on your phone
   (allow "install unknown apps").

The workflow installs Gradle 8.9 itself, so no Gradle wrapper files are needed.
Re-run it any time with **Run workflow**.

## Layout
- `data/` models, DataStore settings, `MarketDataRepository`, `SimulatedOtcDataSource`, `WebSocketOtcDataSource`, `TickBuffer`
- `engine/` the 10 algorithms (`Algorithms.kt`) and the 9/10 consensus `SignalEngine`
- `TradingViewModel.kt` state, cooldown lock, feed switching
- `ui/MainScreen.kt` main screen and settings sheet

## Live feed
`WebSocketOtcDataSource.parse` accepts JSON with `bid`/`ask` (or `b`/`a`) or a single `price`/`p`/`mid`/`rate`/`last`
field. If your broker needs a subscribe message or a different payload, adjust `onOpen`/`parse` in `data/MarketData.kt`.

## Important
Simulated ticks are random, so the signals on the simulator carry no predictive edge. Even on a real feed,
tick-level indicator agreement is not a proven edge, and binary-style trading carries a high risk of loss.
