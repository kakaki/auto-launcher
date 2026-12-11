# Auto Launcher

**English** · [Polski](README.pl.md) · [Deutsch](README.de.md)

A lightweight, fast Android launcher for car multimedia boxes (CarPlay / Android Auto → Android)
and in-car tablets — with built-in **Home Assistant** tiles: open your gate and garage straight
from the car screen, even when you're away from home.

![Apps](docs/screenshots/en/01-apps.png)

> Independent project, not affiliated with Ottocast, Apple, Google or Home Assistant.
> Product names are used only to describe compatibility.

## Where it runs

- **Ottocast Play2Video Pro** (Android 12, Allwinner H618, 1920×720 screen) — where it was built
  and is used daily. Guide and script: [docs/ottocast.md](docs/ottocast.md).
- **Tablets and other Android 10+ devices** in landscape — the layout adapts to the screen
  (tested on a 2560×1600 tablet emulator). On tall screens widgets are arranged in 2–3 rows.

| Tablet: apps | Tablet: widgets in 3 rows |
|---|---|
| ![Tablet](docs/screenshots/pl/08-tablet.png) | ![Tablet widgets](docs/screenshots/en/09-tablet-widgets.png) |

## Features

**Home screen**
- large clock and date, shortcuts (Play Store, Wi-Fi, Bluetooth, Settings)
- RAM, storage, CPU temperature, uptime, Wi-Fi signal strength
- app grid: favorites first, hiding apps, reorder by **drag & drop**
- long-press menu: favorite, hide, app info, uninstall
- **folders**: long-press an app → *Add to folder*; the folder opens as a small window

| Editing apps | App menu |
|---|---|
| ![Editing](docs/screenshots/en/04-apps-edit.png) | ![Menu](docs/screenshots/en/07-menu.png) |

**Android widgets** — the widget panel accepts regular widgets from any app (clock, weather,
music, Home Assistant…), in large or medium size and in your own order. On tablets and most
devices they work as usual.

**Home Assistant tiles (REST API / webhook)**
- live state (refreshed every 5 s): open / closed / moving, on / off
- tap to toggle; gates and locks need a **2-second hold** (so nothing opens by accident)
- home network first, remote address (e.g. Nabu Casa) as fallback — works over your phone's hotspot
- large or medium tiles (two stacked), in one panel with Android widgets
- everything is set up on screen: entity list with search, name, size, order
- also **sensors** (temperature, humidity, door/window), **cameras** (snapshot, tap for full screen),
  **scenes and scripts** (one tap)

| Widgets | Editing widgets |
|---|---|
| ![Widgets](docs/screenshots/en/02-widgets.png) | ![Editing widgets](docs/screenshots/en/03-widgets-edit.png) |

**Recent apps** (stacked-squares button) — switch between recently used apps and close them (✕ or
*Close all*). On Ottocast the system recents button does nothing, because it belongs to the disabled
Launcher3. Needs usage access (Android setting, or
`adb shell appops set pl.kakaki.autolauncher GET_USAGE_STATS allow`).

**Driving mode** (car button) — up to 4 big buttons (HA tiles or apps) filling the whole panel.

**On screen** (settings: pencil → gear)
- **Gate on arrival** — when the device joins your home Wi-Fi, a large *Open gate?* banner appears
  (only after at least 3 minutes away, so Wi-Fi dropouts don't trigger it).
  Nothing opens by itself: you still have to hold the button for 2 seconds.
- **Now playing** — title, cover and ⏮ ⏯ ⏭ of any music app, in the left panel (hidden a minute after pausing).
- **Home Assistant notifications** — messages from the HA companion app shown as a banner
  (e.g. *Gate open for 10 minutes*). Music and notifications need notification access
  (Android setting; nothing is sent anywhere).
- **Weather** under the date, from a Home Assistant `weather.*` entity.
- **Night mode** — by the hour or always: OLED black theme and a dimmed screen.
- **Backup** — export / import of all settings to a file (or over adb: `tools/backup.sh`).
- **Voice to Home Assistant** (blue microphone) — say or type a command (*turn on the garage light*);
  it goes to HA Assist, the answer appears as a banner and is read aloud. Needs a microphone and speech recognition.
- **Volume and brightness** — tap the clock or the stats tile.
- **Weather forecast** — tap the weather line: next hours and days.
- **Music** — progress bar; long-press the card to choose the music source.
- **Screen saver** — after N minutes without touch: big clock, weather, current song; dimmed at night.
- **Driving mode automatically** — a minute after leaving home Wi-Fi the driving panel opens; back home, the apps.
- **When the device starts** — resume music and/or open an app (e.g. ABRP) once after power-on.
- **Warnings** — banner when the CPU is above 85 °C or free memory drops below 300 MB, with a shortcut to close apps.
- **Updates** — checks GitHub releases every 12 h (can be turned off) and installs a new version in the app;
  Android asks for confirmation every time.
- **Profiles** — e.g. *Default* and *Trip*, each with its own apps, tiles, theme and settings; switch in settings or by holding the clock.
- **Calendar** — the next event from Home Assistant calendars next to the weather; tap for the whole week.
- **Home status** — choose doors, windows, gate, locks, alarm or lights: 🏠 ✓ when everything is closed and off,
  and a warning 1.5 min after leaving home Wi-Fi if something is still open.
- **Night mode after sunset** — follows `sun.sun` from Home Assistant instead of fixed hours.
- **Data usage** — megabytes used this month away from home (hotspot) in the Wi-Fi line; hold the stats tile for details.
- **Backup in Home Assistant** — settings are saved automatically in your HA user data (without the HA address and token)
  and restored with one tap after a device reset.

**Languages** — English, Polish, German (follows the system language).

**Appearance** — 8 themes (Night, Graphite, Ocean, Sunset, Forest, Violet, OLED black, system wallpaper).

![Themes](docs/screenshots/en/06-themes.png)

## Installation

1. Download `AutoLauncher.apk` from [Releases](../../releases) or build it yourself (below).
2. Install: `adb install AutoLauncher.apk` (or open the file on the device and allow installs from that source).
3. Press **Home** and choose **Auto Launcher** as the home app
   (or Settings → Apps → Default apps → Home app).

On boxes that force their own launcher (e.g. Ottocast), see [docs/ottocast.md](docs/ottocast.md).

## Home Assistant

In the widget panel: **pencil → blue house icon**. Enter:

- home address (e.g. `http://192.168.1.10:8123`) and optionally a remote one (e.g. Nabu Casa),
- a **long-lived access token** (HA → Profile → Security → Long-lived access tokens),
- optionally webhooks — a fallback that works without a token.

No need to type long addresses on the car screen — send them from your computer over adb:

```bash
cp tools/ha.env.example ha.env   # fill in the values
tools/ha-config.sh ha.env
```

Backup and restore of all settings (the file contains the HA token — keep it private):

```bash
tools/backup.sh export my-launcher.json
tools/backup.sh import my-launcher.json
```

Notification access (music bar, HA notifications) can be granted in Android settings or over adb:

```bash
adb shell cmd notification allow_listener pl.kakaki.autolauncher/.NotifService
```

Tiles can be sent the same way (`HA_TILES`, `HA_MEDIUM` — see `tools/ha.env.example`).
Data stays on the device only (there are no addresses or keys in the code). The config receiver
accepts data only from adb — other apps cannot change the HA address.

> **Why custom tiles if the launcher supports widgets?** On a tablet you can simply add the official
> Home Assistant app widget. On Ottocast (and other Allwinner boxes) the AWBMS background manager
> (`blockBroadcast: true`) does not deliver broadcasts to apps outside the vendor's whitelist —
> their widgets show an empty view, never refresh and ignore taps, and changing the list requires
> root. That's why the launcher has built-in tiles that talk to HA directly: via the REST API with
> a token (live state), or via webhooks without one.

## Building

No Gradle — just the Android SDK (build-tools 36, platform 37) and a JDK (e.g. from Android Studio):

```bash
./build.sh                  # → build/AutoLauncher.apk
adb install -r build/AutoLauncher.apk
```

The first build creates a test signing key `keys/launcher.jks` (not in git).

Demo mode for screenshots (sample tiles, no HA connection):

```bash
adb shell am start -n pl.kakaki.autolauncher/.MainActivity --ez demo true
```

Add `--ez arrive true` or `--ez notify true` to show the arrival or notification banner.

## Safety in the car

Don't watch videos or operate the screen while driving — it's dangerous and illegal in many
countries. Videos only when parked or for passengers.

## License

[MIT](LICENSE)
