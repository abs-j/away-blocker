# Away: notes for coding agents

Android launcher and app blocker. Kotlin, Jetpack Compose, one module (`app`), no server. Behaviour is specified in [SPEC.md](SPEC.md); current work is in [HANDOVER.md](HANDOVER.md).

## Commands
Needs JDK 17 and the Android SDK (`sdk.dir` in `local.properties`).

```bash
./gradlew testDebugUnitTest assembleDebug
```

## Where things are (`app/src/main/java/app/away`)
- `Features.kt`: the list of everything that can be switched on or off. Start here to add a feature.
- `Prefs.kt`: all settings, one-time migrations, and the `Blocking` rules.
- `Nudge.kt`: `DaySummary` (today's total) and the comments. `ScreenTime.kt`: reads usage events.
- `ChatGpt.kt` and `Oauth.kt`: Sign in with ChatGPT and requests on the owner's plan. `Roast.kt`: what ChatGPT is told and when. `CommentsScreen.kt`: its settings.
- `BlockerService.kt`: accessibility service. Blocking, launch delay, unlock pause, lock screen total.
- `TriageListener.kt`, `TriageRules.kt`, `Haiku.kt`: holding notifications and judging urgency.
- `TodayScreen.kt`, `FocusScreen.kt`, `MainActivity.kt` (tabs, Digest, Triage, Launcher settings), `Components.kt` (shared UI), `LauncherActivity.kt` (home screen).

## Rules
- Keep decisions in pure objects (`Nudge`, `DelayRules`, `UsageMath`) with unit tests. Android code calls them.
- Never rename a preference key without a migration; people update in place.
- Loosening a limit takes 30 seconds. Do not add a way around it.
- The lock screen must never name an app.
- Nothing leaves the phone except AI triage with the user's own key, and ChatGPT comments once the user signs in.
- Comments may name only distracting apps and the app being opened, never private apps. Always keep a built-in line as the fallback.
- Follow developers.openai.com/siwc/token-sharing-open-source for ChatGPT. Never use `chatgpt.com/backend-api` or another app's client ID, and never log tokens.
- Never block or limit Phone, Messages, Maps or Settings.

## Testing on a device
- `uiautomator dump` suspends other accessibility services, so blocking and delays stop while it runs. Tap by coordinates.
- After a reinstall the service can take several seconds to rebind.
