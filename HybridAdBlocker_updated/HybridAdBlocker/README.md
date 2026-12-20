# AdShield Hybrid

Android hybrid ad blocker: **no DNS, no VPNService, no root, no network settings changed.**
One app, one dashboard, one master ON/OFF switch controlling every module.

## What it does (and honestly cannot do)

| Area | What works | Limits |
|---|---|---|
| Built-in browser | Real request blocking (`shouldInterceptRequest`), CSS cosmetic hiding, per-page counters | Cosmetic hiding runs after page load, so an ad can flash briefly. Late-inserted ads are caught by two re-runs (1.5 s, 4 s). Main-frame navigations are never blocked. |
| Accessibility module | Finds ad labels and skip/close buttons in other apps; can press a skip/close button, send DISMISS, or (opt-in) scroll past a labelled item | Cannot see ads without a readable label, video ad frames, or web content in Chrome. Cannot remove a view from another app. Text rules depend on app language/version. |
| Chrome / other browsers | Not filterable | Android gives ordinary apps no way to intercept or alter their traffic or page content. Use the built-in browser. |
| Other apps' network traffic | Not blocked | Would need VPN, DNS or root, which are excluded by design. |

Counting rules: an accessibility action is counted **hidden** only after a re-check shows the element is gone or no longer visible. Otherwise it is logged as "could not verify" and counted separately. Browser requests are counted when the empty response is actually returned. "Data saved" is shown as unavailable because it cannot be measured.

## Modules
- `:engine` (pure Kotlin/JVM, unit-tested): rule parser, host/URL/cosmetic/app-rule matching.
- `:app`
  - `core/` settings, stats, protection state, filter list manager (`RuleRepository`), state bus
  - `service/AdAccessibilityService`
  - `tile/ProtectionTileService` (Quick Settings)
  - `ui/` dashboard, Filters (import/export/user rules), Browser

## Filter syntax
Adblock-style subset: `||host^`, URL patterns with `*`, `@@` exceptions, `$third-party`, standard CSS `##selector` and `domain##selector`.
App rules: `app:<package>##text=A,B;desc=C;id=pkg:id/x;class=android.widget.Button;action=CLICK|SCROLL|DISMISS|DETECT`.
Regex rules, resource-type options and procedural cosmetic filters are counted as unsupported and ignored (the dashboard shows how many).
Reusing your old browser extension: send its source; if it uses this syntax it can be dropped in via Filters > Import.

## Permissions
- **Accessibility service**: reads on-screen text/IDs of the foreground app to find ad labels. Nothing is stored or sent.
- **Internet**: used only by the built-in browser to load pages you open.
No analytics, no tracking, no account. Settings and statistics stay on the device.

## Compatibility
minSdk 26 (Android 8.0), targetSdk 35. Quick Settings tile needs API 24+, subtitles API 29+. On Android 13+ a sideloaded APK may need "Allow restricted settings" (App info > three-dot menu) before the accessibility service can be enabled.

## Build
Android Studio: open the folder, run `app`. CLI: `./gradlew :engine:test :app:assembleDebug` (JDK 17, Android SDK platform 35, build-tools 34.0.0).
Output: `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions workflow included (`.github/workflows/build-apk.yml`).

## Performance notes
Events are coalesced to at most one scan per ~800 ms, only the foreground window is inspected, ignored system/launcher/keyboard packages, rules use system find-by-text/id searches rather than walking the full tree, and nothing runs when the master switch is OFF. When OFF the accessibility service stays enabled in system settings but idle; disable it there to unbind it completely.
