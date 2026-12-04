# Tlauncher

A minimal, ad-free Android launcher based on [Olauncher](https://github.com/tanujnotes/Olauncher).

## Features

- Text-only home screen with up to 10 app shortcuts.
- Current weather and conditions, with an optional daily minimum and maximum.
- Configurable weather location using Open-Meteo.
- Today's calendar events, displayed one at a time with a 30-second rotation and swipe navigation.
- Flat settings layout and no promotional prompts.

Weather and calendar features are optional. Calendar access is read-only and stays on the device; weather requests send the selected location to Open-Meteo.

## Download

Development APKs are published in [GitHub Releases](https://github.com/tblt-gr/Tlauncher/releases) after a successful [CI build](https://github.com/tblt-gr/Tlauncher/actions).

Tlauncher uses a separate Android application ID and can be installed alongside Olauncher. Development builds are not stable releases; updating them requires a matching signing key.

## Build

Requirements: Java 17 and Android SDK 36.

```sh
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

The APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

## Development

- `master`: original upstream baseline.
- `develop`: Tlauncher development and CI builds.

Upstream fixes are reviewed and integrated selectively. See [CONTRIBUTING.md](CONTRIBUTING.md).

## Credits and license

Tlauncher is a fork of Olauncher, originally developed by Tanuj and contributors, distributed under the [GNU GPL v3](LICENSE). Original copyright and license notices are retained.

Weather data provided by [Open-Meteo](https://open-meteo.com/).
