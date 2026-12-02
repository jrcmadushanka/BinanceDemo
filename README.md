# Binance Demo

A paper-trading Android app for Bitcoin. It shows the live BTC price from Binance, draws a candlestick chart, and lets you buy and sell BTC with a simulated wallet that starts at **$10,000.00 USD and 0 BTC**. Trades fill locally at the exact live price captured when you confirm. Nothing is ever sent to an exchange.

| Home | Trade review | Filled | Market |
|---|---|---|---|
| <img src="screenshots/02-home.png" width="200"> | <img src="screenshots/04-review.png" width="200"> | <img src="screenshots/05-filled.png" width="200"> | <img src="screenshots/06-market.png" width="200"> |

| Portfolio | History | Offline | Light theme |
|---|---|---|---|
| <img src="screenshots/07-portfolio.png" width="200"> | <img src="screenshots/08-history.png" width="200"> | <img src="screenshots/09-offline.png" width="200"> | <img src="screenshots/13-market-light.png" width="200"> |

More in [`screenshots/`](screenshots/).

## Download

The signed release APK is at **[`dist/BinanceDemo-v1.1.0.apk`](dist/BinanceDemo-v1.1.0.apk)** (11 MB, SHA-256 `281bedd08a67dde5a302f7dd185b9557a31bbb080f02fc1384543a3f1fb5105d`). Install it on any Android 8.0+ device (API 26+) and tap **Try the demo**: no account is needed to use every trading feature.

This APK is built **with Firebase**: email/password and Google sign-in, Remote Config feature flags, push notifications and Crashlytics are all on. It is signed with the same key as v1.0.0, so it installs as an update over it.

A local build from a clean clone has no `google-services.json`, so Firebase features are off there. See [Without Firebase](#without-firebase-clean-clone) and [With your own Firebase project](#with-your-own-firebase-project).

## What it does

- **Market data:** BTCUSDT from Binance, shown as **USD** everywhere. Historical candles over REST, then one WebSocket for live trades and the forming candle.
- **Trading:** market Buy (spend USD) and Sell (sell BTC). Review shows the live estimate; **Confirm captures the quote once** and the order fills at that price, with no network call. USD and BTC update in one database transaction.
- **Portfolio:** both wallets, total value = USD + BTC × live price, profit and loss, allocation, average entry, and a **value-over-time chart** (1D / 1W / 1M / All) rebuilt from the ledger and Binance klines.
- **History:** the chronological ledger of every fill with its transaction id and integrity seal.
- **Accounts:** a local demo profile (works fully offline), plus Firebase email/password and Google sign-in when Firebase is configured. Each profile's data is isolated.
- **Production behaviour:** offline and stale-price handling, a global Binance rate-limit policy, server-clock sync, push notifications, feature flags, an encrypted database and a tamper-evident ledger.

## Requirements

- **JDK 17 or newer** to launch Gradle. The Gradle daemon runs on **JDK 21** (`gradle/gradle-daemon-jvm.properties`; Gradle downloads it if it is missing), because Detekt 1.23 cannot run on JDK 25. The code compiles to Java 17 bytecode.
- **Android Studio** 2026.1.3 or newer (AGP 9.3.3, Gradle 9.5, Kotlin 2.4).
- **Android SDK** platform 37.1 (compileSdk), build tools that ship with it. minSdk 26, targetSdk 37.

## Build and run

### Without Firebase (clean clone)

```bash
git clone <this repo>
cd BinanceDemo
./gradlew installDebug          # or open in Android Studio and Run
```

A build without `app/google-services.json` is fully working: demo profile, live market data, trading, history, portfolio chart, encryption and sealing. Email and Google sign-in are hidden, Remote Config uses the built-in defaults, and push and Crashlytics are no-ops.

### With your own Firebase project

1. Create a Firebase project and add an Android app with package **`com.civdevops.binancedemo`**.
2. Download `google-services.json` into **`app/`** (see `app/google-services.json.example`). It is gitignored and must never be committed.
3. In Firebase Authentication, enable **Email/Password** and **Google**.
4. For Google sign-in, register your signing key's SHA-1 and SHA-256 in the Firebase app settings (`./gradlew signingReport`), then download `google-services.json` again so it contains the web client id.
5. Optional: add the Remote Config keys from the [feature flags](#feature-flags) table, and send test messages from Cloud Messaging.

The Gradle convention plugin applies the Google Services and Crashlytics plugins **only if** `app/google-services.json` exists, and sets `BuildConfig.FIREBASE_ENABLED`. Hilt then binds the Firebase or the local implementation of each service.

#### Keeping the Firebase config safe

The values in `google-services.json` (API key, project id, app id) are compiled into every APK, so anyone can read them from a release build. Hiding the file isn't what protects the project. Restricting the key is.

- **Keep it out of git.** It's gitignored, and CI fails if it, a keystore or `keystore.properties` is ever tracked. gitleaks also scans every push.
- **Give it to CI as a secret.** Run `base64 -w0 app/google-services.json` and save the output as the repository secret `GOOGLE_SERVICES_JSON_B64` (Settings → Secrets and variables → Actions). The release job decodes it, builds, and deletes it afterwards. That job also needs `RELEASE_KEYSTORE_B64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD`.
- **Restrict the API key.** In Google Cloud Console → APIs & Services → Credentials, open the Android key Firebase created:
  - Set the application restriction to Android apps, with package `com.civdevops.binancedemo` and the SHA-1 of your debug and release keys (`./gradlew signingReport`).
  - Limit the API list to the Firebase APIs the app uses: Firebase Installations, Remote Config, Identity Toolkit, FCM Registration and Crashlytics.
- **Trim Auth domains.** In Firebase Authentication → Settings → Authorized domains, keep only the ones you need.

### Release build

```bash
./gradlew assembleRelease
```

R8 full mode, resource shrinking, `debuggable=false` and stripped debug logs. Signing uses `keystore.properties` at the repo root when it exists (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`; gitignored), otherwise the debug key so a clean clone can still build and install a release locally.

## Tests

```bash
./gradlew spotlessCheck detekt lint testDebugUnitTest :domain:test koverVerifyUnit   # CI checks
./gradlew koverHtmlReportUnit         # coverage: build/reports/kover/htmlUnit/
./gradlew connectedDebugAndroidTest   # instrumented tests (emulator or device)
```

| Suite | Count | Result |
|---|---|---|
| Domain (pure JVM, incl. a 10,000-run property test of the trading engine and Konsist architecture rules) | 310 | ✅ all pass |
| Data (Robolectric: Room, DataStore, gateway, stream state machine, sealing, encryption) | 199 | ✅ all pass |
| App ViewModels and Compose UI scenarios on Robolectric | 109 | ✅ all pass |
| Design system (formatter, chart geometry) | 18 | ✅ all pass |
| Instrumented on an API 37 emulator: app UI scenarios 37, data (real SQLite, SQLCipher, Keystore, tamper tests) 32 | 69 | ✅ all pass |

Unit coverage (Kover, enforced in CI): **95.3% lines, 85.5% branches** (gates: 90% / 85%; `:domain` alone ≥ 95% lines).

**UI tests:** Compose UI scenario tests cover splash, login, trading, history, portfolio reset, deep links, recovery, offline and rate-limit states, the portfolio chart (range switch, empty state with Retry, TalkBack summary), the device-risk banner and the integrity lock. The same tests run on Robolectric in the unit suite and on a device. Manual QA ran on an emulator; no physical device was used.

## Architecture

```mermaid
flowchart LR
    subgraph app[":app (Compose, Hilt, Navigation 3)"]
        UI[Screens + ViewModels]
    end
    subgraph domain[":domain (pure Kotlin)"]
        UC[PlaceMarketOrder use case]
        TE[TradingEngine]
        POL[RateLimitPolicy · BackoffPolicy · ServerClock]
        INT[IntegritySealer]
        PH[PortfolioHistoryCalculator]
    end
    subgraph data[":data"]
        GW[BinanceGateway]
        WS[MarketStreamManager]
        DB[(Room + SQLCipher)]
        FB[Firebase adapters]
        KS[Android Keystore]
    end
    UI --> UC --> TE
    UC --> DB
    UI --> WS --> GW --> BIN[(Binance REST / WS)]
    WS --> POL
    DB --> INT
    INT --> KS
    UI --> FB
```

| Module | Contents |
|---|---|
| `:domain` | Pure Kotlin/JVM: money types, `TradingEngine`, use cases, policies, ports. No Android, Firebase, Room, OkHttp or Compose imports (enforced by Konsist tests). Written test-first. |
| `:data` | Binance REST (Retrofit) and WebSocket (OkHttp) behind `BinanceGateway`, Room + SQLCipher, DataStore, Firebase and Keystore adapters, Hilt modules. Retrofit and OkHttp only in `data/binance/okhttp`. |
| `:app` | Compose UI, ViewModels, navigation, notifications. |
| `:core:designsystem` | Theme, `MoneyFormatter`, Canvas candlestick and line charts. |
| `:core:testing` | Shared fakes and test runner. |

The code is kept ready for Kotlin Multiplatform: the domain uses no `java.*` outside `java.math` in the money package, parsers take `String`, DAOs are suspend/Flow only, and platform services sit behind interfaces.

## Trading and rounding policy

- Money is `BigDecimal` only: **USD 2 dp, BTC 8 dp, price 2 dp**. No `Float`/`Double` on any money path.
- **Rounding always favours the house:**
  - Buy: `qty = floor(spend / price, 8)`, `cost = ceil(qty × price, 2)`. The cost can never exceed the spend.
  - Sell: `proceeds = floor(qty × price, 2)`.
  - Valuation: the BTC part is floored to the cent.
- Balances never go negative; quantity > 0; minimum notional **$1.00**; minimum quantity 1 satoshi.
- Every wallet change goes `PlaceMarketOrder` → `TradingEngine` → **one Room transaction** (wallet version check, trade insert, integrity seal). A retried order id returns the original fill (idempotent).
- The quote is captured once at Confirm. If it is older than 5 s, or trading is halted, disabled or locked, the order is refused with a typed error. If the price moved more than 0.5% since Review, the user sees a warning first.

## Offline and stale-price policy

- Status chip on every screen: **Live**, **Connecting**, **Reconnecting in Ns**, **Offline**, **Paused (rate limit) until hh:mm**, **Price stale**, **Unavailable in region**.
- A price older than **5 s** is stale. Stale or offline means trading is disabled with the reason shown; wallets, history and the portfolio stay usable.
- The splash runs a Binance check (3 s bound) and **warns but never blocks** (offline, region-blocked, rate-limited).
- The chart is cached in the database and shown offline; after reconnecting, the gap is backfilled from REST (or the latest page is reloaded if the gap is too long).
- The socket stops 5 s after the app goes to the background and resumes in the foreground. Network changes are followed through `ConnectivityMonitor`.

## Binance rate-limit policy

- **One door:** every REST call and every new WebSocket goes through `BinanceGateway`. Requests are built only from an allowlist (GET only, fixed symbol).
- After a **429 or 418**, nothing in the app calls Binance until the cooldown ends (from `Retry-After`, or 60 s / 3 h fallbacks). The cooldown is **persisted** and survives restarts and reboots; it is never shortened. When it ends, exactly **one probe** is sent; a failed probe doubles the cooldown (capped at 24 h).
- Non-essential calls wait when the used weight reaches 80% of the limit. At most 2 concurrent REST calls; identical in-flight requests share one result.
- **Exactly one WebSocket per process**, renewed before Binance's 24 h limit (new socket first, then switch). Reconnects use exponential backoff with jitter (1 s → 60 s) and a budget of 20 attempts per 5 minutes.
- Host failover only on connection-level failures, never on 4xx. 403/451 (region) and TLS failures stop retries for the session.
- `/api/v3/time` keeps a server-clock offset (monotonic clock between syncs), used for trade timestamps and candle timing.

## Security summary

| Area | Control |
|---|---|
| Network | TLS only, system CAs, cleartext off (`network_security_config.xml`); user CAs trusted in debug builds only. Host and path allowlist, no redirects. **No certificate pinning**: we don't control Binance's or Google's certificates. |
| Local data | Room database encrypted with **SQLCipher**; its random 32-byte passphrase is wrapped by an Android Keystore AES-GCM key (StrongBox when available). Backups excluded. Key loss leads to an explicit recovery screen ("Start fresh"), never silent data loss. |
| Ledger integrity | Every trade carries `HMAC(trade ‖ previous MAC)` and the wallet a seal, with a per-profile Keystore HMAC key. The seal is checked before every trade and the whole chain is replayed at sign-in. Any mismatch locks trading; history stays readable and **Reset portfolio** is the only way forward. |
| Device risk | Root and emulator heuristics shown as a dismissible warning. Never enforced, never sent anywhere, easy to bypass by design. |
| Notifications and deep links | Only the launcher activity is exported. Explicit intents, immutable `PendingIntent`s, route allowlist (`home`, `history`, `market`), routes held until signed in. Push payloads never trade. Private lock-screen visibility. |
| Logs and crashes | Release builds strip debug logs. Crash reports are redacted (no emails, tokens or amounts). |
| Secrets | None in the repo. `google-services.json`, keystores and `keystore.properties` are gitignored; CI runs gitleaks. |

**Limits:** a ledger that lives only on the device can be made **tamper-evident, not tamper-proof**. Someone with root and runtime hooks can use the Keystore keys or read the passphrase from memory, and can roll back the whole database to an older consistent snapshot. Real money would need a server-authoritative ledger. There is no in-app lock: the app relies on the device lock screen.

## Feature flags

Defaults live in `data/src/main/res/xml/remote_config_defaults.xml`. Remote Config only changes these values; it never changes accounting, security or rate-limit rules. Invalid values fall back to the default.

| Key | Default | Effect |
|---|---|---|
| `PING_BINANCE_ON_START` | `true` | Run the Binance check at the end of the splash. |
| `ALLOW_DEMO_USERS` | `true` | Show "Try the demo". If every sign-in option is off, the demo is shown anyway. |
| `ALLOW_EMAIL_LOGIN` | `true` | Show email/password (needs Firebase). |
| `ALLOW_GOOGLE_LOGIN` | `true` | Show Google sign-in (needs Firebase and a web client id). |
| `INITIAL_DEMO_CREDIT_USD` | `10000` | Starting USD for **newly created** profiles only (clamped 100–1,000,000). |
| `ENABLE_TRADING` | `true` | Allow new orders. |
| `ENABLE_PORTFOLIO_RESET` | `true` | Show "Reset portfolio". |
| `ENABLE_PUSH_NOTIFICATIONS` | `true` | Register for FCM and subscribe to topics. |
| `ENABLE_PORTFOLIO_HISTORY_CHART` | `true` | Show the value-over-time chart. |
| `ENABLE_DEVICE_RISK_WARNING` | `true` | Show the root/emulator warning. |

## Push notifications

Send from the Firebase console to the topics `all_users` or `announcements`, or to a single installation. Data keys: `channel` (`announcements`, `market_updates`, `security_alerts`) and `route` (`home`, `history`, `market`). Completed trades post a local receipt on the `trade_activity` channel. Remote messages carry no account data.

## Known limitations and future work

- **Binance availability:** Binance blocks some regions (HTTP 451) and some networks. The app shows "Unavailable in region" and stays usable offline, but live prices and trading need a network where the market-data API works.
- **Google sign-in on your own build** needs your signing key's SHA-1 registered in your Firebase project. The demo and email sign-in work everywhere.
- **Background notification messages** are drawn by the FCM SDK on the default channel, without our public (lock-screen) version.
- One symbol (BTC/USD) and market orders only; no fees, limit orders or cloud sync.
- Linking a demo profile to an account is not supported.
- Not built: in-app biometric lock, chart timeframe switcher, crosshair/zoom, notification centre, screenshot tests, App Check.
- Dependencies are deliberately pinned (AGP 9.3, Room 2.8, which SQLCipher needs) and should be upgraded after submission.

## AI assistance

This project was developed with an AI coding assistant (Claude Code, by Anthropic) working from a written implementation plan. The author set the scope, approved the design decisions and reviewed the result. Every change was built and its tests were run before it was committed.
