# Away

Spend less time on your phone, without missing what matters.

Away is an Android app that blocks the apps that pull you in, holds notifications while you focus, and gives you a calm, text-only home screen that shows your screen time and has something to say about it. Everything runs on your phone.

## Features

- **Focus.** One switch and an optional daily schedule. Block your distracting apps, hold notifications, or both.
- **Switch anything on or off.** Every feature has its own switch on one tab, and remembers it. Need an app? Wait 30 seconds and it unlocks for 10 minutes.
- **Quiet notifications.** During Focus, notifications wait in a digest and come back when Focus ends, even if your phone restarts. Urgent ones still come through: verification codes, people you mark as VIPs, calls to call back, emergencies, travel changes and security alerts.
- **Optional AI triage.** Add your own Anthropic or OpenRouter key to judge everything the rules do not catch.
- **Optional AI comments.** Sign in with ChatGPT to have your own plan write the comments and a fresh roast on each challenge, using your name, goals, the time and your week. Or use your own AI key.
- **A calm home screen.** Today's screen time, a roast or some encouragement, a few pinned apps as text, and instant search. Distracting apps disappear during Focus.
- **Lock screen total.** Today's screen time while the phone is locked. App names are never shown there.
- **Unlock pause.** A calm 5 second pause after you unlock, so you can decide whether you really want to go in. Every unlock, or only in Focus.
- **Challenge.** Solve a small puzzle to open a distracting app, and another after every 10 minutes of using it. It shows a dot for every minute you have spent there today, pink once you pass yesterday. A banner counts down the last 30 seconds.
- **Launch delay (optional).** Add a countdown before the apps you choose.
- **Lockout hours.** Distracting apps stay shut at night, with no unlock.
- **Screen time.** Per-app time today, a 7-day chart, and daily limits that block an app until midnight. Phone, Messages, Maps and Settings are never limited. Away suggests adding apps you use a lot to your distracting list.
- **Let a chat through.** From the digest, let one chat (or a whole app) through Focus for 30 minutes, an hour, four hours or always.
- **Weekly stats.** Distracting-app opens per day, blocked attempts and pickups.

## Install

1. Download the newest Away APK from [Releases](../../releases) on your Android phone (Android 10 or newer).
2. Open it and allow installing from your browser or file manager when asked.
3. Open Away and follow the setup. It explains each permission before asking.

Because Away is installed from a download, Android hides its Accessibility switch until you allow it: open **App info** for Away, tap **⋮**, choose **Allow restricted settings**, then turn Away on in **Accessibility**. The setup walks you through this.

## Permissions

| Permission | Why |
|---|---|
| Accessibility | See which app is in front, to block your chosen apps during Focus, show challenges and pauses, and lock the screen on double tap. It never reads your messages, typing or screen content. |
| Notification access (optional) | Hold notifications during Focus and bring them back afterwards. |
| Usage access (optional) | Read how long each app was on screen, for screen time, comments and daily limits. Stays on your phone unless you turn on AI comments. |
| Notifications | The lock screen total and urgent alerts. |
| Battery unrestricted (optional) | Keeps blocking running. |
| Home app (optional) | Use Away's home screen. |
| Internet | Only used if you sign in to ChatGPT or add your own AI key. |

## Privacy

Nothing leaves your phone unless you sign in to ChatGPT or add your own AI key. See [PRIVACY.md](PRIVACY.md).

## Build from source

Requires JDK 17 and the Android SDK (platform 35).

```bash
./gradlew assembleDebug
```

Release builds are signed with a key from `keystore.properties` (not in the repository):

```
storeFile=/path/to/release.jks
storePassword=...
keyAlias=away
keyPassword=...
```
