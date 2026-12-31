# "Away": Android app blocker (v1)

**Platform:** Android only, native Kotlin + Jetpack Compose, sideloaded APK. Soft enforcement (easy to disable).

## 1. Instant block, no preview, quit
- AccessibilityService detects a blocked app opening, immediately goes Home, and covers the screen with an opaque overlay so no app content is visible.
- Then kills the app's background process (`killBackgroundProcesses`) so it cold-starts next time. True force-stop is not possible on Android.
- Blocked list is user-editable (Instagram, TikTok, X, YouTube, Reddit by default). Phone, Messages, Maps, Settings are never blocked.
- Blocking is on or off via a manual toggle plus one daily schedule (start/end time).
- Unlock: open this app, wait a 30 second countdown, then blocking pauses for 10 minutes.

## 2. Screen time and comments
- Away shows today's total screen time, never time away. It appears on home under the clock, on the Today tab, in the unlock pause and on the lock screen. Every place adds up the same thing: apps that can be opened from a launcher (`DaySummary`).
- Under the total is one comment (`Nudge`). It calls out the most-used distracting app by name from 20 minutes ("Did you really need 30 minutes of Instagram already? It's only 11am."). Otherwise it judges the total against a 3 hour day spread over 7am to 11pm. From 11pm to 4am it tells you to sleep.
- Tone: Mix (roast a bad stretch, encourage a good one; default), Roast me, Be nice. The line changes each hour.
- Built-in comments are written in the app, with no AI and no network. They are the default and the fallback.
- Optional ChatGPT comments (`AI_COMMENTS`, off until sign-in): on home, Today and the unlock pause, one line at most every hour. The shield asks for a new line each time and show a line they already have if it is late. 12 angles are used in turn and the last 12 lines are sent so they do not repeat. At most 150 requests a day. The lock screen always uses built-in lines.
- The lock screen shows the total only while locked and never names an app.

## 3. Notification triage
- During focus, suppress all notifications and store them.
- Classify each as urgent or not with a cheap LLM (Claude Haiku 5.5, `claude-haiku-5-5`):
  1. Skip the LLM for obvious cases: calls, alarms, OTP/2FA = urgent; known promo/social-like categories = not urgent.
  2. Everything else goes to Haiku with a short fixed prompt. Input: app name, sender, title, text (truncated to ~300 chars), plus your VIP contact names. Output: strict JSON `{"urgent": bool, "reason": "<8 words"}`, `max_tokens` ~40, temperature 0.
  3. Prompt defines urgent as: needs a human response or action within about an hour, or time-sensitive money/safety/travel/health. Marketing, social activity, and news are never urgent.
  4. Fail-safe: on timeout (3s), no network, or bad JSON, treat as urgent if sender is a VIP, otherwise queue to digest and retry once.
- Urgent: re-post as a distinct high-priority alert showing the reason. Everything else goes to a digest screen.
- Cost/latency control: classify at most once per notification, dedupe identical text, batch bursts from the same chat into one call, cap daily calls.
- Privacy: notification text is sent to the API. Redact phone numbers, numbers 4+ digits, emails, and links before sending; never send notifications from a user-chosen "private apps" list (banking, health by default); no logging of content. Feature is opt-in with a clear disclosure.
- VIP names match whole words ("Mom" does not match "moment").
- If Away's notifications are turned off, held notifications stay held (and in the digest) until they are turned on again.
- If notification access is revoked, everything held is put back at once.
- API key: entered by you in settings, stored in Android Keystore-backed encrypted storage. Never hardcoded in the APK. (A small proxy server is the upgrade if this is ever distributed.)
- No on-device model and no learning loop in v1.

## 4. Launcher (Olauncher-style, same APK)
- `LauncherActivity` is a HOME activity; user sets Away as default home app. `MainActivity` stays as settings (long-press home to open).
- Home: clock, date, today's screen time with a comment under it (needs Usage access, taps to the Today tab), held count, pinned apps as plain text. Pure black, text only.
- Focus mode: while blocking is active, home shows only the first 4 pinned apps and blocked apps are hidden from home and drawer until the existing unlock pause.
- Swipe up: search-first drawer (prefix, word prefix, substring, initials, subsequence; a lone match auto-opens after 400 ms unless you keep typing). Swipe left: camera (or chosen app). Swipe right: phone (or chosen app). Double tap: lock screen (accessibility action).
- Long-press an app: pin, rename, per-app launch delay (off/5/10/15/30 s with cancel), set as swipe app, hide. Hidden apps are restored in the Launcher tab of settings.
- Cut: intent prompt, daily wallpaper.

## 5. Focus tab and features
- `Feature` (Features.kt) lists everything that can be switched on or off, with its group, default, required permission and parent. The Focus tab is drawn from it. To add a feature: add an entry, check `Prefs.isOn` where it acts, and give it a row in `FocusScreen`.
- Groups: While Focus is on (block apps, hold notifications, let urgent ones through, AI triage), All day (daily limits, challenge, launch delay, lockout hours, unlock pause), Screen time (home, lock screen, comments).
- Each switch is remembered on its own. Turning Focus on brings back your choices; it only picks both blocking and holding when neither is chosen. Turning the last one off turns Focus off.
- A feature that lacks its permission says so in its row, with a link to grant it.
- One Focus switch and one optional daily schedule.
- During a hold, urgent notifications break through once as a high-priority alert, unless Let urgent ones through is off. Everything else returns when Focus ends.
- The 30 second unlock pauses only app blocking for 10 minutes; notifications stay held.
- Turning Daily limits off while limits are set takes 30 seconds, the same as raising one.

## 6. Screen time
- Phone, Messages, Maps, Settings, Contacts and the Play Store are never limited or blocked. Raising or removing a limit takes a 30 second wait; lowering is instant.
- Held notifications are re-posted as the app's own notification (reply buttons, conversation style) in a quiet channel; after a process restart only the text survives. If Android refuses the original (it links to a contact Away may not read), a copy with the same text and buttons is shown. Each one stays held until it is showing again.
- Today tab (Usage access permission): today's total and comment, pickups, 7-day bars, per-app time today, distracting-app opens this week.
- Tap an app to set a daily limit; reaching it blocks the app until midnight and removes it from home and search.

## 7. Digest quick actions
- Each digest item has chips: do not hold that chat (or the whole app) for 30 min, 1 hour, 4 hours or always. A chat is matched by app plus notification title. Applies at once (held items for that app are released) and lists under "Not held" with a Hold again button.

## 8. Unlock pause
- After unlocking, the shield (section 9) shows today's phone time and the comment. Continue unlocks after 5 seconds; Lock phone is always available.
- On every unlock, or only while Focus is running. Not shown during calls.

## 9. The challenge, launch delay and the shield
- Challenge (on by default): every distracting app needs one puzzle to open, then another after each 10 minutes (1 to 120) of using it. No other wait and no daily number of opens. Five kinds of puzzle; a wrong tap gives a new one of another kind.
- Only time with the app in front and the phone unlocked counts. Coming back within a minute carries on; after that, opening it is a new challenge. A call keeps the turn going without using it up. The count is per app and kept in memory, so a restart asks again.
- A banner shows the last 30 seconds, then the shield covers the app.
- Phone, Messages, Maps and Settings never have a challenge.
- Launch delay (off by default): a countdown (5/10/15/30/60/120 s) on any app, set by long-pressing it in the launcher, from the Launcher tab, or on the Distracting apps page while delays are on. With a challenge, the countdown comes first. Without one, the app reopens freely for 60 seconds, extended while you stay in it.
- Turning the challenge off, making the interval longer, or taking an app off the distracting list takes 30 seconds.
- One look for every full-screen pause (`ShieldView`): solid indigo, status line, headline, a dot per minute, a sentence, a solid button for the way out and a quiet one to go on. Dots past yesterday's pace are pink; minutes not reached yet are faint. Used by the challenge, launch delay, unlock pause, and blocked and closing covers.
- A hard block always wins. Otherwise, opening the app by any route shows the shield. The app opens only when you go on, never by itself. From Away's home screen the app is only started then. On other routes it is already running, so it is covered at once, its sound is paused, and leaving (Close, Home, Recents, locking) closes it and removes it from Recents. Going to another app or taking a call only drops the shield. Left alone for 3 minutes, it goes Home.
- Points: 5 for closing at the shield, 10 when time was up, which also adds to the streak. Going on when time is up ends the streak.
- The launcher shows the shield itself only if the accessibility service is not running.

## 10. Lockout hours
- Off by default, 22:00 to 07:00. Distracting apps are blocked, separately from Focus, and the 10 minute unlock does not apply. Turning it off or moving the hours takes 30 seconds.

## Screens
Four tabs: Today, Focus, Digest, Launcher. Distracting apps, Triage, AI comments and Challenge are pages opened from Focus.

## Permissions
Accessibility, Notification access, Display over other apps, Usage access, Contacts, Battery optimization exemption.

## Milestones
1. Spike: detect, go Home, overlay, measure flash on your phone.
2. Block list, toggle, schedule, unlock.
3. Indicator.
4. Notification triage: capture/suppress/digest, then Haiku classifier with rule shortcuts.

## Cut from v1
Usage limits, stats and streaks, second counter, on-device model, feedback learning, tiered strictness, location/NFC triggers, multiple sessions.

## Main risks
Android 14+ ignores `killBackgroundProcesses` for other apps, so "quit" is not possible there; the overlay plus Home action is the whole mechanism. YouTube may enter picture-in-picture. Recents may show a thumbnail of the blocked app. Notifications are visible briefly before being cancelled (DND filter not implemented).
Brief flash before Home on some devices; manufacturer battery killers stopping services; process kill is partial.
