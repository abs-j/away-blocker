# Handover

Updated 25 December 2026. Merged into `main` from `claude/chatgpt-roasts`, including `feat/today-screen-time-and-feature-toggles`.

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
