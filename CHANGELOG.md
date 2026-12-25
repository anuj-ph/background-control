# Changelog

## 1.4

- Fixes background usage switches ignoring taps in long lists. The fast scroll bar was taking them
- Tapping anywhere in a switch's column works, instead of opening App info on a near miss
- Says so when Android doesn't allow a change

## 1.3

- Fixes switches getting stuck: the connection could wait forever for a reply it had already had
- Background data flips faster
- A tap is no longer lost while another switch is finishing
- Going back early, or flipping Android's switch yourself, no longer locks the other switches
- Keeps its connection while you visit an Android page, and reconnects by itself if it drops

## 1.2

- Fixes setup saying Developer options are off when they are on. Android 17 hides this from apps
- Before pairing, shows the real background usage, and a dash for background data instead of off
- Changes background data on Android's own page, so both always match and the setting survives a restart
- Remembers the last settings while it reconnects

## 1.1

- New name: Stop Background Apps (was Background Control)
- Setup skips what is already done
- The box for the pairing code pops up when the code appears
- Switches show before setup, greyed out

## 1.0

- Lists apps with switches for background data and background usage
- Pairs with Wireless debugging once, then turns it on only while the app is open
