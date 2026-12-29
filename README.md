<p align="center"><img src="icon.png" width="112" alt="Stop Background Apps icon"></p>

# Stop Background Apps

An Android app that lists your apps with two switches each: **Background data** and **Background usage**. They are the same settings as in Android's App info, without opening each app's page.

## Set up, once

Made for Android 17, over Wi-Fi. It also installs on Android 16.

1. Install `stop-background-apps.apk` from [Releases](../../releases). For a new version, uninstall the old one first: each build has its own key.
2. Tap **Pair**, open **Wireless debugging**, turn it on and tick **Always allow on this network**, or Android asks every time.
3. Tap **Pair device with pairing code** and type the code in the notification that pops up.

If Developer options are off, the app takes you to **Build number**. Tap it 7 times, then tap **Pair** again.

Before pairing, Android only lets the app see background usage. Background data shows a dash.

## Use

- Flip a switch. Android normally keeps the setting after a restart, and if you uninstall this app.
- The app saves every switch you turn off. If any are on again when you open it, tap **Restore** to turn them all off again, or **Leave on** to keep the change. Background data takes a second or two for each app.
- **Turned off only** shows the apps you have limited. **Turn everything on** is in the ⋮ menu.
- **Background data** opens Android's own page for a moment, flips the switch there and comes back. Android cancels changes made any other way.
- Tap an app to open its App info page.
- **Background data** off stops mobile data and other metered networks in the background. Android still allows Wi-Fi.
- **Background usage** off stops push messages to that app completely, and its alarms, music and syncing. Leave it on for chat, banking, sign-in codes and VPN.
- On a new Wi-Fi network, Android asks once more.
- A greyed-out switch is one Android won't let change. Tap it to see why.

## Why it needs Wireless debugging

Android doesn't let one app change these settings for another. Wireless debugging lets this app ask as you. The app turns it on when you open the app and off when you leave, or within 13 minutes if you leave from an Android page it opened or the app is closed too early. **Force stop** can leave it on, until you next open and leave the app or restart the phone. While the app is connected, Android shows a **Wireless debugging connected** notification.

To switch it by itself, the app gives itself Android's `WRITE_SECURE_SETTINGS` permission when it first connects. It uses it only for this.

Android forgets a pairing that isn't used for 7 days. Then tap **Pair again**. To keep pairings, turn on **Disable adb authorisation timeout** in Developer options, which also keeps every computer you have allowed.

## Development

- [SETUP.md](SETUP.md): build, test and release
- [CHANGELOG.md](CHANGELOG.md): releases
- [PRIVACY.md](PRIVACY.md): privacy
