# Setup

## Release

1. Branch, raise `versionName` in `app/build.gradle`, add to `CHANGELOG.md`.
2. Open a pull request. It runs the tests and posts a test build under **Releases**.
3. Try the test build, then merge. That posts the release.

Merging without a new version makes no release. Each build is signed with a new throwaway key, so uninstall the old version before installing a new one. That also removes the pairing and the saved switches.

## Tests

- `LimitsTest`, `DataPageTest` and `SavedTest`: run with every build.
- `tests/phone.py`: pairs the app on an emulator, flips the switches and checks what Android has. It uses about 20 build minutes, so start it by hand: **Actions > Phone test > Run workflow**.

## Libraries

- [libadb-android](libadb/README.md) (Apache-2.0), kept here with one fix
- [Conscrypt](https://github.com/google/conscrypt) (Apache-2.0)
- [Bouncy Castle](https://www.bouncycastle.org) (MIT)
- [spake2-java](https://github.com/MuntashirAkon/spake2-java) (LGPL-3.0), unchanged
