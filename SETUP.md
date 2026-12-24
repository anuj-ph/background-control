# Setup

## Release

1. Branch, raise `versionName` in `app/build.gradle`, add to `CHANGELOG.md`.
2. Open a pull request. It runs the tests and posts a test build under **Releases**.
3. Try the test build, then merge. That posts the release.

Merging without a new version makes no release. New builds install over old ones and keep the pairing.

## Tests

- `LimitsTest`: reads Android's answers.
- `tests/phone.py`, on GitHub: pairs the app on emulators, flips both switches and checks what Android has.

## Libraries

- [libadb-android](https://github.com/MuntashirAkon/libadb-android) (Apache-2.0)
- [Conscrypt](https://github.com/google/conscrypt) (Apache-2.0)
- [Bouncy Castle](https://www.bouncycastle.org) (MIT)
