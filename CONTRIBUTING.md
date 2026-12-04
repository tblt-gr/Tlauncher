# Contributing to Tlauncher

Tlauncher aims to stay minimal, distraction-free and ad-free.

## Before opening a PR

- For anything beyond a small, obvious fix, open an issue first describing the proposed change and its purpose.
- Keep PRs focused on one concern.
- Work from `develop`; preserve `master` as the upstream baseline.

## Building the project

- Android Studio, Kotlin, compileSdk 36 / minSdk 24 / targetSdk 36, JVM target 17.
- Run `./gradlew assembleDebug` and `./gradlew testDebugUnitTest`.
- Check GitHub Actions before merging.

## Code style and commits

Match the existing Kotlin and XML style. Use short, descriptive English commit titles, following the original project's style. Do not mix unrelated changes in a commit.

## Licence

GPLv3: by contributing, you agree your changes are licensed under the same terms.
