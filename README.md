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

## Notifications from Home Assistant

Home Assistant can show a message in the top right corner of the TV, over whatever app is open, Cable TV
included. The remote keeps controlling the app underneath. The Home-button service draws the message and listens
for it on port 8767, so that service has to be on.

The bell button beside Settings shows the TV's address and key, and **Show a test message** previews one. Each
TV has its own key. Give the TV a fixed address in the router so it doesn't change.

In Home Assistant's `configuration.yaml`, add one entry per TV:

```yaml
rest_command:
  notify_living_room_tv:
    url: "http://192.168.1.50:8767/notify"
    method: post
    headers:
      authorization: "Bearer thekeyfromthetv1"
    content_type: "application/json"
    payload: >-
      {{ {
        "title": title | default(""),
        "message": message | default(""),
        "image": image | default(""),
        "color": color | default(""),
        "duration": duration | default(""),
        "tag": tag | default("")
      } | to_json }}
```

Restart Home Assistant once after adding it. Then any automation or script can use it:

```yaml
action: rest_command.notify_living_room_tv
data:
  title: Front door
  message: Someone is at the door
  color: "#FF5252"
  duration: 15
  tag: front-door
```

| Field | Meaning |
| --- | --- |
| `title`, `message` | The text. At least one of them is needed |
| `image` | An http or https picture the TV can reach by itself. It appears once it has loaded |
| `color` | The stripe down the side, such as `#FF5252`. Amber when left out |
| `duration` | Seconds on screen, 1 to 120. 8 when left out |
| `tag` | A new message with the same tag replaces the one on screen |

Up to three messages show at once, newest on top. Messages are not kept: one sent while the TV is off or asleep
may not be seen. The key travels over plain HTTP, so don't open port 8767 to the internet.

## Updates

Every push to `main` builds a signed release and publishes it as `build-<run number>` on this repo's
Releases. Each time Lounge comes on screen (at most once an hour) it checks for a newer build and shows
**Update Lounge**, **Update Cable TV** or **Update apps** next to Settings: Lounge also watches Cable TV's
releases on dallasjanssen/cabletv. The circular-arrows button beside Settings checks right away instead of
waiting for the hourly check. OK downloads and installs each one, Cable TV first, through a
PackageInstaller session, so Lounge becomes the installer of record and Android 12+ may skip the prompt
next time. Cable TV updates are started by a press, never silently, so a recording is never cut off.
Lounge's own updates name Lounge as the installing store, so Android doesn't apply side-loaded "restricted settings",
which would switch off the Home-button service. Android still shows a confirmation when it requires one.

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
