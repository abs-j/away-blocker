# Handover

Updated 26 December 2026. Current work is on `claude/merge-screenbreak`, not merged into `main`.

## Current objective: ScreenBreak merged into Away (1.1.0)
Away is the one place for launch delays, every ScreenBreak Android feature lives here, and every full-screen pause looks like ScreenBreak's Be present shield. Behaviour is in SPEC.md sections 8 to 11.

Decisions:
- This reverses the earlier plan to keep the shield in ScreenBreak and remove delays from Away. The ScreenBreak Mac app is not affected.
- Breaks run inside the accessibility service, so no overlay permission, foreground service or boot receiver is needed.
- The distracting apps list is the shield list. ScreenBreak's per-app list, settings, points and history are not imported.
- Challenge and timed windows are on by default, as in ScreenBreak. Lockout hours and breaks are off.
- The app no longer opens by itself when the wait ends; you tap Continue.

Verified: `./gradlew testDebugUnitTest assembleDebug assembleRelease`, 103 tests pass, including ScreenBreak's own checks ported. Shield, challenge, break, blocked and unlock screens rendered to images off-device and compared by eye.

Verified on the S23 (26 December 2026, debug build installed as an update, settings kept, no crash), with Prime Video:
- Shield on a direct start with a ChatGPT roast within 2 seconds, then two puzzles solved, then the app.
- Leaving and coming back inside a window is free. Banner in the last 30 seconds, time-up shield, Close goes Home, 10 points and a streak of 1.
- Breaks: preview countdown, a real break, breathing, a short hold does nothing, a full hold skips, the hold grows by a second after a skip.
- Focus, Timed windows and Screen breaks pages.
- ScreenBreak's shield covers Away's when both watch an app (seen on Instagram), so it has to be turned off there.

Not on the phone yet: the last build, where a break preview goes on to a 5 second sample, and "Try it" and "Pause for" are laid out better. **Timed windows on the phone were left at 1 minute by testing; put them back to 10.**

Not verified: from Away's home search, Recents and a notification; music pausing and resuming; breaks during a call and with the camera; snooze; lockout hours; unlock pause.

When testing over adb, run the steps as one script on the phone and check the screen before each tap. Away reopens on the tab it is given, not on the last page.

Known limits: time spent on the shield counts as time in the app, and unticking a distracting app during lockout or Focus lets it open.

The S23 has the debug build, signed with this Mac's debug key. The release build cannot update it: that would need an uninstall, which erases settings.

Next: install the last build, then turn off Be present and breaks in ScreenBreak there (Away shows a reminder while it is installed). Life Journal reads breaks from ScreenBreak's provider and needs a small change to read `app.away.breaks`.

# Earlier work
Merged into `main` from `claude/chatgpt-roasts`, including `feat/today-screen-time-and-feature-toggles`.

## Objective
Make usage and focus settings easier to reach, understand and switch on or off. Replace time away with today's screen time plus a roast or encouragement.

Then: personal, time-aware comments written by the user's own ChatGPT plan, as in ScreenBreak 1.7.

## Done
- ChatGPT comments: sign-in, settings page (Focus, Comments, Written by ChatGPT), hourly comment, a roast on each launch delay, built-in fallback.
- Tabs are now Today, Focus, Digest, Launcher. Distracting apps and Triage are pages opened from Focus.
- `Feature` list with one switch each. Focus remembers its choices.
- Time away removed everywhere: Focus ring, unlock pause, launch delay, lock screen, stats.
- Screen time and a comment on home, Today, lock screen and unlock pause.
- Onboarding asks for Usage access. Private apps use an app picker instead of package names.
- Fixed: Home during a launch countdown left it on screen and counted an open; home and Usage showed different totals; dark status bar icons in settings.
- Fixed a crash when a hold ended with a notification that links to a contact: Android refuses it, so a copy with the same text and buttons is shown (`Posting`, `TriageListener.restoreHeld`). Notifications leave the held list only once shown.
- Launch delay: from Away's home the app only starts when the countdown ends (`delayBeforeLaunch`). Other routes are covered at once, and leaving closes the app and removes it from Recents (`leaveDelay`, `closeApp`).

## Decisions
- Leaving a countdown for another app or a call does not close the delayed app, because closing passes through Recents.
- Built-in comments stay the default and the fallback: free, private and offline. ChatGPT is opt-in and uses the official Sign in with ChatGPT, not an API key.
- The user asked for no emulator testing. Test on the phone.
- Turning Daily limits off takes 30 seconds, or it would bypass the wait on single limits.
- The old "Streak 1h+" unlock pause becomes Every unlock.

## Verified
- `./gradlew testDebugUnitTest assembleDebug`: 86 tests pass.
- API 36 emulator, upgraded from old settings: home, Today, Focus, launch delay, daily limit, unlock pause, lock screen, urgent on and off.
- The contact crash was reproduced on the old build and is gone on the fixed one, same steps (scheduled hold end, API 36 emulator).
- Installed on the S23 as an update; services running, permissions kept.
- Launch delay on the S23 with Instagram: home search (Home, Back, run to zero), Recents (Never mind), direct start (Home).
- With ChatGPT comments: installed on the S23 as an update, blocker and notification services running, no crashes. The phone was locked, so the new screens were not looked at.
- Fixed a loop that asked ChatGPT for a new comment every few seconds, because the home screen's clock was behind the comment's time (`CommentPlan`). On the S23, no requests in 25 seconds on Away's home screen.
- The user signed in to ChatGPT in Away on the S23 and reports it works (25 December 2026).

## Not verified
- Whether ChatGPT answers within a 5 second launch delay. After 3 seconds the current comment is shown instead.
- Locking the phone during a countdown (should close the app on unlock), and leaving a countdown for another app or a call.
- The screens on the phone, a real contact message restored there, and the new onboarding step.
- Named-app roasts appear from 20 minutes in one app; covered by unit tests only.

## Known issues
- An app opened from a notification or another app can show for about 0.2 s before the countdown covers it; Android reports the window only once it is up.

## Next
- Try it on the phone for a day.
- `claude/pause-smooth` and `claude/away-round2` are not merged. Both will conflict here in `BlockerService.kt` and `Stats.kt`.
