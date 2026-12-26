# Away privacy policy

Last updated: 26 December 2026 (screen breaks and timed windows)

Away is built to work entirely on your phone. There is no Away account, no analytics, no ads and no servers run by Away.

## What Away reads

- **Which app is in front**, through Android's Accessibility service, so it can block the apps you chose, show pauses before them and lock the screen on double tap. It also reads app names you tap on a home screen and the Recents screen, to close a blocked app. It does not read your messages, what you type, or other screen content.
- **Notifications**, only if you turn on notification access, so Focus can hold them and bring them back later.
- **How long each app was on screen**, through Android's Usage access, which you grant yourself in Settings. This powers the Today tab, the total and comment on your home screen, the total on your lock screen (which never names an app), the pauses and daily limits. The comments are written on the phone, without AI, unless you turn on AI comments (see below). Usage is read from Android's own history on the phone when one of these is shown or a limit is checked; Away does not keep a copy of it (only the limits you set), and none of it is sent anywhere unless you turn on AI comments.
- **Whether the phone is locked, and calls.** Away notices when you unlock the phone to show the unlock pause, and checks whether a call is ringing or active (so the pause never covers a call). It does not read call contents, numbers or contacts.
- **For screen breaks, only while they are on:** that the screen was touched (never where or what), whether a video is playing, and whether the camera, microphone or a second display is in use. Away does not access the camera, microphone or any picture or sound.
- **The list of installed apps**, to let you pick distracting apps and to power the home screen.

## What Away stores

All of this is stored only on your phone, in Away's private storage:

- Your settings, distracting apps, pinned apps, schedule, daily app limits, which features are on and the apps or chats you chose to let through while Focus is on.
- Held notifications and the digest (title, text, app, time). Digest entries are deleted after 24 hours, and you can clear them at any time.
- Daily counts for the stats card (opens, blocked attempts, phone pickups, breaks), kept for a month.
- Timed windows: how many each app used today and when the current one ends, plus your points.
- Per-app screen time is not stored by Away; it is recalculated from Android's usage history each time.
- Your AI key and ChatGPT sign-in, if you add them, encrypted with the Android Keystore.
- For ChatGPT comments: your ChatGPT email address, the name and goals you enter, and the last 12 lines it wrote.

Uninstalling Away deletes all of it. Away turns off Android backup, so none of it is copied to the cloud.

## Sharing with Life Journal

Off unless you turn it on under Screen breaks. The Life Journal app on the same phone can then read how many breaks you finished, skipped and snoozed on each of the last 30 days. No other app can.

## What leaves your phone

Nothing, unless you add your own AI key or sign in to ChatGPT.

**AI triage, with your own key:** for notifications that the on-device rules do not already decide, Away sends the app name, the notification title, up to 300 characters of its text and your VIP names to the provider you chose (Anthropic or OpenRouter) to ask whether it is urgent. Before sending, it removes phone numbers, numbers of four or more digits, email addresses and links. Notifications from apps you mark as private are never sent. The provider's own privacy policy applies to that request. Away limits this to 200 requests a day.

**AI comments, if you sign in to ChatGPT or choose to use your own key for them:** about once an hour while you use the phone, and each time an app is paused, Away sends OpenAI (or your key's provider) your name and goals, the time and date, your total phone time and pickups, and the minutes spent in your distracting apps and the app you are opening, for today and the last 7 days, plus recent lines so they do not repeat. When an app is paused it adds how often you opened that app today, when you last left it, and your timed windows. Apps you mark as private and all other apps are never named. Requests use your own ChatGPT plan or key, and that provider's privacy policy applies. Away limits this to 150 a day. Sign out in Away, or disconnect it in ChatGPT settings, to stop.

## Contact

Questions or concerns: open an issue at https://github.com/abs-j/away-blocker.
