# The Door

> A self-imposed digital blocker for Android, designed to resist your future self.

*"Some doors are best left unopened."*

The Door is a free, open-source Android app that helps you reduce access to apps and websites you want to stay away from. Unlike standard screen time tools, it assumes that the user will try to disable it, so instead of relying on reminders or easy-to-dismiss timers, it combines multiple Android system mechanisms into a layered barrier that makes impulsive bypasses genuinely difficult.

There is no subscription, no account, no internet connection, and no data collection of any kind.

> **Note:** The Door probably cannot be published on the Google Play Store due to its use of the Accessibility Service API for enforcement purposes. It is distributed exclusively through GitHub.

## Screenshots

| Dashboard | Onboarding |
|---|---|
| ![dashboard](screenshots/dashboard.jpg) | ![onboarding](screenshots/onboarding.jpg) | 

## Protection Layers

The Door can combine up to six independent layers depending on your goals. Disabling one does not remove the others:

| Layer | What it does | When it applies |
|---|---|---|
| **Accessibility Service** | Detects when a blocked app opens and immediately redirects you away | Always |
| **Device Admin** | Prevents The Door from being uninstalled without first disabling admin rights, and locks the screen after a burst of rapid block attempts | Always |
| **System Restrictions** | Blocks access to Developer Options, VPN settings, accessibility settings, and more | Always |
| **RethinkDNS** | Filters DNS queries to block domains at the network level | Social media (DNS blocking), adult content, or gambling |
| **Firefox + Extensions** | Replaces Chrome as your browser, with uBlock Origin and BlockNSFW enforced | Adult content |
| **Pause & Choose** | Adds a short, unskippable reflective pause before a designated app opens — only "Open app" releases it | Apps you designate (optional, per app) |

The more layers you configure, the harder the system is to bypass. If you only want app time limits, the Accessibility Service alone is enough, the other layers add depth for stricter use cases. Pause & Choose is the one layer that works with you instead of against you: it does not block anything by itself, it inserts a deliberate moment between the impulse and the app.

## Features

### App Blocking and Limits
- Fully block any installed app
- Set a daily time limit per app (in minutes), with warnings at 15, 5, and 1 minute remaining. Limits are set per day of the week — a day with no entry has no limit, and a 0-minute entry blocks the whole day
- Set a maximum number of daily opens per app
- Schedule block windows by day of the week and time range
- Rapid-block lockout: five blocks within ten seconds (for example, repeatedly forcing your way back into a blocked app) lock the screen through Device Admin

### Gradual Reduction
Set an initial usage value and a goal. The Door automatically reduces your daily limit by ~10% each week until the goal is reached, no willpower required to keep tightening the limit.

### Time Saved Metrics
The main dashboard shows how many minutes you saved today, this week, and since installation, calculated from your historical usage versus your configured limits.

### Redirect on Block
When a blocked app is triggered, The Door can send you back to the home screen, back to The Door itself (with an optional motivational message you wrote during setup), or directly to another app of your choice, such as an e-book reader. The message reminds you of the reason you set the block in the first place.

The destination is **resumed, never relaunched**: The Door shows your message on its existing instance and the redirect target keeps its tabs and position instead of restarting. About a second after the redirect, The Door verifies you actually left the blocked app — if you tapped back fast enough to stay, it blocks again (bounded, so it can never loop).

### Pause & Choose
The one layer that works with you instead of against you. You designate an app and write a short **personal commitment** — a sentence to yourself about why you want to change this behaviour, shown when a block happens, with an optional image of your choosing.

From then on, opening that app starts a pause instead of a block: a timed session in four phases (**Pause → Notice → Reflect → Choose**), each one gated by a button that only unlocks when its timer runs out. There is no skip and no countdown to race.

- Only **"Open app"** releases the app — and it releases the *same* instance, exactly where you left it
- Leaving before that (back, home, notifications, screen off) abandons the session and **re-triggers the pause** the next time you open the app, so there is nothing to game
- After continuing, a tolerance window (at least 30 seconds, or your configured pause length if longer) lets you step out and back — notifications shade, a quick switch — without being paused again; the window **restarts on every return**, so short outings never burn it down, and a genuinely longer absence pauses again
- An optional **in-app re-pause** can be configured per app: it measures only the time you spend *inside* the app — time away never counts against you — and fires only while you are there

Everything (commitment, image, per-app durations) is staged with the rest of your configuration and saved only on your device.

### System Protections (20 toggles)
Individual toggles to restrict access to system settings that could be used to disable The Door:

**Recommended**
- Accessibility settings
- Settings popups (contains small Settings windows: Bluetooth and Wi-Fi dialogs, app uninstall confirms, split-screen Settings)
- Developer Options
- The Door's own uninstall screen
- App info screens (blocks force-stop, data wipe, and admin deactivation)
- Language settings
- Secure Folder (blocks adding apps on Samsung devices)

**Additional**
- Safe mode restart via power menu (also locks the screen when the side button settings dialog opens)
- VPN configuration
- Quick Settings tile editing (prevents adding toggles such as VPN next to notifications)
- Private DNS settings
- Unknown apps installation (warning: this can also block updating The Door itself)
- Auto Blocker
- Auto restart (Samsung Device Care's scheduled restart)
- Alert center (where the Accessibility Service can be turned off)
- Firefox uninstall (requires adult content selected during onboarding)
- Firefox settings and extensions (requires adult content selected during onboarding)
- Firefox: uBlock Origin (requires adult content selected during onboarding)
- Firefox: BlockNSFW (requires adult content selected during onboarding)
- RethinkDNS uninstall

### Third-Party PIN
A trusted person, a friend or family member, sets a 6-digit PIN that you should never know. This PIN is required to access The Door's settings. The idea is that you cannot unlock your own restrictions impulsively: changing your configuration requires asking someone else.

The PIN is never stored in plaintext. Only an **Argon2id** hash is kept (64 MiB memory cost, 3 iterations, 16-byte random salt), in plain **SharedPreferences** that is excluded from every backup rule — there is no cloud copy, no keychain entry, and nothing to steal from a backup.

### Zero Trust Mode
Locks all configuration permanently with no PIN and no unlock mechanism. Depending on which protections you enabled, the only way to reconfigure or uninstall The Door after enabling Zero Trust may be a factory reset. Use with caution.

### Bilingual Support
The app and its system-level keyword detection (used to block settings screens) support **English** and **Brazilian Portuguese**, switchable at any time from a toggle on the main dashboard. Your device language should be set to one of these for full protection coverage.

## Installation

### Download

Go to the [Releases](../../releases) page and download the latest APK.

### Install

Transfer the APK to your Android device and open it to install. You will need to allow installation from unknown sources when prompted.

Minimum Android version: **Android 8.0 (API 26)**

### Supporting Apps

Depending on your goals, The Door works alongside external apps for deeper protection. The onboarding checklist guides you through what to install based on what you want to block.

**[RethinkDNS](https://play.google.com/store/apps/details?id=com.celzero.bravedns)** - DNS filtering and VPN firewall. Needed if you want to block social media domains, adult content, or gambling sites at the network level.

**[Firefox for Android](https://play.google.com/store/apps/details?id=org.mozilla.firefox)** - Required only for adult content blocking, due to its extension support. Install these extensions from within Firefox:
- **[uBlock Origin](https://addons.mozilla.org/firefox/addon/ublock-origin/)** - Content filtering
- **[BlockNSFW](https://addons.mozilla.org/en-US/firefox/addon/blocknsfw-porn-adult-content/)** - Image-level NSFW blocking

Neither app is required if you only want app time limits or blocking.

## Setup Overview

The Door walks you through setup in a guided sequence:

1. **Onboarding** - Choose what you want to control: social media and apps, adult content, or gambling. Includes an interactive checklist for configuring RethinkDNS, Firefox, and extensions
2. **App Limits** - Configure blocking, schedules, daily limits, max opens, and Pause & Choose designation per app
3. **Redirect Config** - Choose what happens when a blocked app is triggered
4. **Recovery Settings** - Write your personal commitment, choose whether it is shown on blocks, and pick an optional pause image
5. **Protection Settings** - Enable system-level restrictions
6. **Verification Checklist** - Confirm all permissions and components are active
7. **Lock** - Choose between a third-party PIN (handed to someone you trust) or Zero Trust mode (no unlock at all)

After locking, the dashboard becomes your active monitoring screen.

## Privacy

The Door has no internet permission, it cannot make network requests of any kind. There is no telemetry, no analytics, no remote configuration, and no data sent anywhere. All configuration is stored locally on your device. There are no accounts, no sign-up, and no cloud sync.

## Limitations

- System-level keyword detection for blocking settings screens currently supports **English and Brazilian Portuguese only**. If your device is set to another language, some protection toggles may not work correctly.
- Zero Trust mode may be irreversible without a factory reset, depending on which protections you enabled. Make sure your setup is complete and correct before enabling it, and always keep a backup of your device data.
- The Door does not block content accessed through apps it cannot monitor (e.g., embedded browsers within other apps). RethinkDNS, if configured, handles domain-level filtering for those cases.
- USB debugging (ADB) can bypass some restrictions. Disabling it is recommended before activating the app, and is included in the final verification checklist.
- This is a non-commercial personal project, shared with the hope that it can help people. How you configure and use it is your responsibility.

## Permissions

| Permission | Purpose |
|---|---|
| Accessibility Service | Core enforcement, detects when blocked apps open and redirects away |
| Usage Access | Calculates the average daily usage time of apps and is the fallback to app usage tracking |
| Device Administrator | Prevents The Door from being uninstalled without disabling admin rights first |
| Post Notifications | Sends warnings when a daily limit is about to be reached (15, 5, and 1 minute left) |
| Query Installed Apps | Enumerates installed apps so you can configure restrictions for each one |

The Door does not request the internet permission.

## License

Licensed under GPL v3.0 - see [`LICENSE`](./LICENSE) for details.
