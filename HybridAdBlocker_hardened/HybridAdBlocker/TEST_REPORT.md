# Technical Test & QA Report — HybridAdBlocker (AdShield Hybrid)

## Environment Note
This updated project was audited, fixed, and statically verified in an offline Linux sandbox containing OpenJDK 17 and Python 3, **without** the Android SDK (`ANDROID_HOME` unset), `kotlinc`, Gradle dependency cache, or outbound internet access.

**Honesty statement:**
- No Android APK was compiled or generated in this environment.
- No Gradle/JUnit test run was executed in this environment after the edits (`:engine:test` was previously reported as 10/10 passing before our additions; 1 new test was added and existing tests were expanded to 11 total tests—run `./gradlew :engine:test` in Android Studio or GitHub Actions to verify).
- No real Android device or emulator tests were performed.
- No ads are claimed to be blocked on a device until verified.

## Status Summary
| Item | Result |
|---|---|
| Phase 1: Full project inspection (all Kotlin, XML, Gradle, manifest, assets) | **Completed** |
| Phase 2: Bug fixes, safety & security hardening | **Completed** |
| Static XML well-formedness (11 XML files) | **Passed** |
| App resource & `R.*` cross-reference check (excluding Material3 / `android.R.*`) | **Passed** |
| Kotlin delimiter balance check (17 `.kt` files) | **Passed** |
| DNS / VPN / root API absence check | **Passed** (only `android.permission.INTERNET` declared) |
| `default_filters.txt` rule syntax audit | **46 rules: 31 network, 11 cosmetic, 4 app rules, 0 unsupported** |
| `:engine` JVM unit tests (11 tests) | **Not re-run** (no `kotlinc`/Gradle cache in offline sandbox) |
| `:app` Android compile / debug APK | **Not built** (no Android SDK / Maven access in offline sandbox) |
| Real-device / emulator testing | **Not performed** |

## Changes Applied (Phase 2)
### Filter Engine (`:engine`)
- `RuleSet.kt`: Added `allowHostsThirdParty` set so `@@||host^$third-party` exceptions only allow third-party requests instead of whitelisting first-party traffic; deduplicated `cosmeticSelectorsFor()` using `LinkedHashSet` with lowercase host normalization.
- `RuleSetBuilder.kt`: Fixed `@@||host^$third-party` classification, made `$third-party`/`$3p` option parsing case-insensitive and whitespace-tolerant, and rejected malformed `app:` package names (must be `*` or contain `.`).
- `RuleEngineTest.kt`: Expanded to 11 tests covering third-party exceptions, uppercase options, cosmetic deduplication, `class` selector filtering, and invalid `app:` package rejection.

### Core & State Sync (`:app/core`)
- `Protection.kt`: Fixed honest status reporting so modules report `"No active app rules loaded"` / `"No active browser rules loaded"` (`Status.PARTIAL`) when 0 relevant rules are loaded instead of falsely reporting `ACTIVE`. Added `Protection.requestTileUpdate(ctx)`.
- `AppSettings.kt`: Calls `Protection.requestTileUpdate(appContext)` on every master/module/aggressive toggle so the Quick Settings tile stays in sync even when the shade is closed.
- `RuleRepository.kt`: Hardened `delete(name)` against path traversal (`File(dir, File(name).name)` + parent check), triggers tile sync after rule reload, and fixed misleading KDoc on `exportTo`.
- `Stats.kt`: `reset()` now cancels pending delayed flush and writes immediately to disk.

### Accessibility Service (`AdAccessibilityService.kt`)
- Skips invisible/offscreen views (`node.isVisibleToUser`) before counting detections or acting.
- Refuses to `CLICK` or `DISMISS` editable text fields (`node.isEditable`).
- Replaced separate ancestor loops with `performOnAncestor()` that safely recycles every intermediate parent `AccessibilityNodeInfo` allocated on API < 33.
- Stops `CLICK` ancestor traversal before scrollable containers or containers exceeding 25% of the active window area (prevents pausing video players or clicking full-screen surfaces).
- Deduplicates overlapping candidates returned by multiple selectors in the same rule scan.
- Tracks `pendingVerifyNodes` and recycles them cleanly in `onUnbind`/`onDestroy`.
- Guards delayed verification with `connected && Protection.a11yActive()` and handles `node.refresh()` errors honestly.
- Includes `contentDescription` and quantized dimensions in the dedup signature.
- Expanded `isIgnored()` to skip `phone`, `dialer`, `emergency`, `packageinstaller`, and `permissioncontroller`.
- Skips scheduling scans when the foreground app has zero matching rules.

### Built-in Browser (`BrowserActivity.kt`)
- Hardened WebView settings: `safeBrowsingEnabled = true`, `mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW`, `setGeolocationEnabled(false)`, `javaScriptCanOpenWindowsAutomatically = false`.
- Cancels pending delayed cosmetic injection callbacks on `onPageStarted` and `onDestroy`.
- Checks `web.url == url` before delayed cosmetic injection so selectors from a previous page never leak onto a newly loaded page.
- Prevents duplicate `"Blocked X requests"` log entries when `onPageFinished` fires multiple times for the same load.
- Updates URL bar and `pageHost` on SPA navigation (`doUpdateVisitedHistory`).
- Strips `\r`/`\n` from user-entered addresses.

### Filters UI, Manifest & CI
- `FiltersActivity.kt` + `strings.xml`: Added confirmation dialog before deleting an imported filter list.
- `AndroidManifest.xml`: Added `android:windowSoftInputMode="adjustResize"` on `FiltersActivity`.
- `.github/workflows/build-apk.yml`: Updated `build-tools;34.0.0` to `build-tools;35.0.0` to match `compileSdk = 35`.

## Build Instructions (Generate Verified APK)
```bash
# Option A: Local CLI (JDK 17 + Android SDK platform 35 + build-tools 35.0.0)
./gradlew :engine:test :app:assembleDebug

# Option B: Android Studio
# Open the HybridAdBlocker folder, sync Gradle, and run the 'app' configuration.

# Option C: GitHub Actions
# Push to GitHub; .github/workflows/build-apk.yml runs :engine:test and :app:assembleDebug
# and uploads app/build/outputs/apk/debug/app-debug.apk as an artifact.
```

## Real-Device Testing Checklist (NOT RUN)
| App / Scenario | Ads detected | Hidden (verified) | Could not block | False positives | Perf impact | Notes |
|---|---|---|---|---|---|---|
| YouTube (Skip ads button) | | | | | | |
| Facebook (Sponsored, aggressive OFF vs ON) | | | | | | |
| Instagram (Sponsored, aggressive OFF vs ON) | | | | | | |
| Chrome (expected: unsupported) | | | | | | |
| Built-in browser (3 ad-heavy sites) | | | | | | |

Verify on device:
1. Master switch ON/OFF from dashboard and Quick Settings tile stay in sync (both with shade open and closed).
2. Disabling Accessibility permission immediately changes dashboard status to **Partially active** and Quick Settings tile to **INACTIVE**.
3. Disabling all filter lists in Filters changes status to **Partially active** ("No active browser/app rules loaded").
4. When Master switch is OFF, zero scanning, zero clicking/scrolling, and zero WebView request blocking occur.
5. Built-in browser blocks ad domains (`||doubleclick.net^`, etc.) and never blocks main-frame navigation.
6. Navigating quickly in the built-in browser does not leak cosmetic counts from the previous page.
7. Typing "Skip ad" into a search bar or text field is never clicked or dismissed by Accessibility.
8. Import and export round-trip works; deleting an imported list prompts for confirmation.
9. Reset stats immediately clears counters and activity log (survives app restart).
10. Battery usage check after 1 hour of normal device use.
