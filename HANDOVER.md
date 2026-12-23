# Handover

Updated 23 December 2026. Branch `feat/today-screen-time-and-feature-toggles`, based on `claude/away-screen-time-focus-99deec`.

## Objective
Make usage and focus settings easier to reach, understand and switch on or off. Replace time away with today's screen time plus a roast or encouragement.

## Done
- Tabs are now Today, Focus, Digest, Launcher. Distracting apps and Triage are pages opened from Focus.
- `Feature` list with one switch each. Focus remembers its choices.
- Time away removed everywhere: Focus ring, unlock pause, launch delay, lock screen, stats.
- Screen time and a comment on home, Today, lock screen and unlock pause.
- Onboarding asks for Usage access. Private apps use an app picker instead of package names.
- Fixed: Home during a launch countdown left it on screen and counted an open; home and Usage showed different totals; dark status bar icons in settings.

## Decisions
- Comments are fixed lines in the app, so they are free, private and offline.
- Turning Daily limits off takes 30 seconds, or it would bypass the wait on single limits.
- The old "Streak 1h+" unlock pause becomes Every unlock.

## Verified
- `./gradlew testDebugUnitTest assembleDebug`: 71 tests pass.
- API 36 emulator, upgraded from old settings: home, Today, Focus, launch delay, daily limit, unlock pause, lock screen, urgent on and off.

## Not verified
- On a real phone, and the new onboarding step.
- Named-app roasts appear from 20 minutes in one app; covered by unit tests only.

## Next
- Install on the phone and try it for a day.
- `claude/pause-smooth` and `claude/away-round2` are not merged. Both will conflict here in `BlockerService.kt` and `Stats.kt`.
