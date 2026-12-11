# Lounge

A clean, ad-free home screen for Google TV, built around the Cable TV app (`com.dallas.cabletv`).

- **Watch Live TV** opens Cable TV on the last channel (`cabletv://live`), and shows that channel, what's on, how far in it is and what's next. Cable TV 128 or later shares it. **Guide & On Demand** opens Cable TV's main screen.
- **Favorite channels** shows Cable TV's favorites for the active profile, with logo, what's on now and a progress bar. OK tunes to the channel (`cabletv://channel?id=…`). Cable TV 96 or later shares them through its read-only `com.dallas.cabletv.favorites` provider, which only Lounge may read.
- **Your apps** shows every installed TV app with its banner art. Hold OK (or press Menu) on an app to open it, hide it, or see its app info. **Move** picks the app up: Left and Right carry it along the row, OK drops it there, and Back cancels.
- At power-on it opens Cable TV automatically, with Lounge underneath.

## How it becomes Home

Google TV doesn't let another launcher be the default Home. Disabling Google's launcher makes the setup app's
recovery screen loop, and disabling the setup app (`com.google.android.tungsten.setupwraith`) **deletes the
saved Wi-Fi networks**, so leave both enabled.

Instead, Lounge includes an accessibility service, `HomeButtonService`, that:
- catches the remote's Home button and opens Lounge;
- replaces Google's home screen whenever it appears anyway; and
- opens Cable TV the first time that happens after each power-on.

Its config only subscribes to window changes from Google's launcher package.

## Updates

Every push to `main` builds a signed release and publishes it as `build-<run number>` on this repo's
Releases. Each time Lounge comes on screen (at most once an hour) it checks for a newer build and shows
**Update Lounge**, **Update Cable TV** or **Update apps** next to Settings: Lounge also watches Cable TV's
releases on dallasjanssen/cabletv. The circular-arrows button beside Settings checks right away instead of
waiting for the hourly check. OK downloads and installs each one, Cable TV first, through a
PackageInstaller session, so Lounge becomes the installer of record and Android 12+ may skip the prompt
next time.

Checks use GitHub's ETag: the answer is cached per repo and an unchanged repo replies 304, which does not
count against GitHub's unauthenticated rate limit. When a release asset carries a SHA-256 `digest`, the
download must match it or it is discarded. Before installing, Lounge compares the APK's signing certificate
with the installed app's and says "This build is signed with a different key" instead of attempting an
install that Android would refuse.

**Overnight install.** A daily job (JobScheduler, `OvernightUpdateService`) installs a pending Cable TV
update without a press, only when all of these hold: the local time is between 02:00 and 05:00, Cable TV's
`/meta` answered and reports `busy=0` (a `busy=1` older than 6 hours counts as stale), Lounge is not on
screen, the digest and signature checks passed, and Lounge is Cable TV's installer of record (otherwise
Android would ask for confirmation). If `/meta` is unavailable (an older Cable TV) it never auto-installs.
Next time Lounge opens, the update pill reads "Cable TV was updated overnight" once. Lounge's own update
always needs a press, because it restarts the Home service. Run the job by hand with
`adb shell cmd jobscheduler run -f com.dallas.lounge 4201` and read why it did or did not install with
`adb logcat -s LoungeOvernight` (it still refuses outside 02:00 to 05:00).

Lounge's own updates are marked as a store install (`PACKAGE_SOURCE_STORE`) so Android doesn't apply
side-loaded "restricted settings", which would switch off the Home-button service. Android still shows a
confirmation when it requires one.

Release signing reads `LOUNGE_KEYSTORE_PATH`, `LOUNGE_KEYSTORE_PASSWORD`, `LOUNGE_KEY_ALIAS` and
`LOUNGE_KEY_PASSWORD` from the environment or Gradle properties (repo secrets in CI). Without them a
local release build is signed with the debug key and can't update an installed release.

## Build and install

Needs JDK 17 (Android Studio's bundled one works) and the Android SDK.

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
adb shell settings put secure enabled_accessibility_services com.dallas.lounge/com.dallas.lounge.HomeButtonService
adb shell settings put secure accessibility_enabled 1
# One-time owner choice (App info → Allow restricted settings), so updates keep the service on:
adb shell appops set com.dallas.lounge ACCESS_RESTRICTED_SETTINGS allow
# Lets Lounge install its own updates without the "install unknown apps" screen:
adb shell appops set com.dallas.lounge REQUEST_INSTALL_PACKAGES allow
```

**Don't force-stop Lounge** (`am force-stop`, or Force stop in App info). Android switches off a force-stopped app's accessibility service, so Home goes back to Google's screen until you run the two `settings put` lines above again.

The release build is minified, which makes Compose start several times faster than a debug build, and it is signed with the local debug key so it can be sideloaded.

## If Home goes back to Google's screen

The Home-button service is off. Check with
`adb shell settings get secure enabled_accessibility_services`, and turn it back on with the two
`settings put` lines above. Two things switch it off: force-stopping Lounge, and installing a Lounge APK
through Android's installer screen (for example from a file manager), which Android treats as
side-loaded and restricts. Lounge's own updater avoids the second.

## Remove

```sh
adb shell settings put secure enabled_accessibility_services null
adb uninstall com.dallas.lounge
```
