<p align="center"><img src="icon.png" width="112" alt="Stop Background Apps icon"></p>

# Stop Background Apps

An Android app that lists your apps with two switches each: **Background data** and **Background usage**. They are the same settings as in Android's App info, without opening each app's page.

## Set up, once

Made for Android 17, over Wi-Fi. It also installs on Android 16.

1. Install `stop-background-apps.apk` from [Releases](../../releases).
2. Tap **Pair**, open **Wireless debugging**, turn it on and tick **Always allow on this network**, or Android asks every time.
3. Tap **Pair device with pairing code** and type the code in the notification that pops up.

If Developer options are off, the app takes you to **Build number**. Tap it 7 times, then tap **Pair** again.

Before pairing, Android only lets the app see background usage. Background data shows a dash.

## Use

- Flip a switch. Android keeps the setting after a restart, and if you uninstall this app.
- **Background data** opens Android's own page for a moment, flips the switch there and comes back. Android cancels changes made any other way.
- Tap an app to open its App info page.
- **Background data** off stops mobile data and other metered networks in the background. Android still allows Wi-Fi.
- **Background usage** off can delay notifications and stop alarms, music or syncing in that app.
- On a new Wi-Fi network, Android asks once more.
- A greyed-out switch is one Android won't let change.

## Why it needs Wireless debugging

Android doesn't let one app change these settings for another. Wireless debugging lets this app ask as you. The app turns it on when you open the app and off when you leave, or within 13 minutes if you leave from an Android page it opened. While it is on, Android shows a **Wireless debugging connected** notification.

Android forgets a pairing that isn't used for 7 days. To keep it, turn on **Disable adb authorisation timeout** in Developer options.

## Development

- [SETUP.md](SETUP.md): build, test and release
- [CHANGELOG.md](CHANGELOG.md): releases
- [PRIVACY.md](PRIVACY.md): privacy
