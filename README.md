# Tlauncher

A minimal, ad-free Android launcher based on [Olauncher](https://github.com/tanujnotes/Olauncher).

## Features

- Text-only home screen with up to 10 app shortcuts.
- Current temperature and a weather icon. Set the city and the daily minimum/maximum display independently in settings.
- Today's events from an Android calendar or an iCalendar export. Rotate events with a configurable interval or scroll through all of them on one line.
- Compact settings with dedicated weather and calendar controls.

### Fossify Calendar

Tlauncher reads visible Android calendars by default. To use a particular Android calendar, select it under **Settings → Weather and calendar → Calendar source**. This list also includes Android calendars that are hidden from the default view. The home screen reads Android events on return and when Android reports changes, with a 30-second fallback.

For events in Fossify's private **Local calendar**, use **Export events to an .ics file** and select that calendar in the export dialog. In Tlauncher, choose the exported file under **Calendar source → Choose an .ics file**. Tlauncher reads the selected document on the device. Export the calendar again and select the new file when your events change. For live updates, select the same shared Android calendar in both apps.

### Settings backup

Use **Settings → Backup** to export or restore launcher preferences, home and swipe assignments, hidden apps, custom app names, and widget settings. Import replaces these preferences after confirmation. The file contains settings data. Android manages app installation, launcher permissions and pinned app actions, and may require you to grant access again after reinstalling. Select your original iCalendar document again if its access grant expired.

## Privacy

Tlauncher has no ads, trackers, analytics, or account and disables Android cloud backup of its settings. Calendar access is read-only. Calendar events and screen time stay on the device, and a manual settings export is saved to a destination you choose.

- Optional weather sends the entered city search and its language, or the selected location's coordinates, to Open-Meteo.
- External links and explicit web searches open in the user's browser.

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
