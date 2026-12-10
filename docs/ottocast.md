# Auto Launcher on Ottocast Play2Video Pro

**English** · [Polski](ottocast.pl.md) · [Deutsch](ottocast.de.md)

Guide for the **Ottocast Play2Video Pro** box (Android 12, Allwinner H618, 2 GB RAM,
1920×720 screen). Everything is done over adb from a computer — no root, no flashing.
Every step can be undone.

> At your own risk: software changes may affect the warranty.
> Do not uninstall the vendor apps responsible for CarPlay / Android Auto
> (`com.ap.play`, `com.android.auto`, `com.liaoyuan.mylink`).

## 1. adb connection

The box has two adb modes. One is enough; Wi-Fi is the most convenient.

### A. Over Wi-Fi (recommended)

1. On the car screen, connect the box to Wi-Fi (Settings → Wi-Fi) — the same network as your computer
   (at home, or your phone's hotspot).
2. Find the box's IP (Settings → Wi-Fi → network name, or the client list in your router).
3. Connect — the port is always **65535**:

```bash
adb connect 192.168.1.50:65535
adb devices                          # should show: 192.168.1.50:65535  device
```

Network adb works **without authorization** (no "Allow USB debugging?" prompt),
so keep the box on trusted networks only.

### B. Over USB cable (when Wi-Fi is not an option)

The box's USB port normally pretends to be an iPhone for CarPlay, so a computer doesn't see it as an adb device.
This is switched in the vendor's hidden menu:

1. Settings → About → tap the system version **5×** → *Engineering Mode*.
2. *Factory production setup* → code **126** → *Back Entry* → **ADB USB Switch**.
3. Connect the box to the computer with a cable:

```bash
adb devices                          # device "Play2VideoPro-…"
```

The same switch can be set with a command (handy for switching back to Wi-Fi once you have adb):

```bash
adb shell setprop persist.ly.adb.config usb    # adb over cable
adb shell setprop persist.ly.adb.config wifi   # adb over network, USB back to CarPlay (default)
```

> **Important:** in USB adb mode **CarPlay / Android Auto in the car does not work**. When you're done,
> switch back to `wifi` (menu or the command above) and reboot the box before connecting it to the car.

### Screen mirroring on the computer

[scrcpy](https://github.com/Genymobile/scrcpy) shows and controls the box's screen from your computer
(Cmd/Ctrl+C / V works between computer and box — handy for pasting addresses and tokens):

```bash
scrcpy -s 192.168.1.50:65535 --no-audio
```

## 2. Script

```bash
./build.sh                                   # or download the APK from Releases into build/
tools/ottocast.sh 192.168.1.50 status        # what is set
tools/ottocast.sh 192.168.1.50 install       # allows APK installs and installs the launcher
tools/ottocast.sh 192.168.1.50 home          # Auto Launcher as the home screen
tools/ottocast.sh 192.168.1.50 timezone Europe/Berlin
tools/ottocast.sh 192.168.1.50 faster        # 0.5× animations (optional)
tools/ottocast.sh 192.168.1.50 debloat       # disables unneeded apps (optional)
tools/ottocast.sh 192.168.1.50 ha ha.env     # Home Assistant settings (optional)
```

Script messages follow the system language (English, Polish, German); force one with `AL_LANG=en|pl|de`.

Undo everything (the vendor launcher becomes the home screen again):

```bash
tools/ottocast.sh 192.168.1.50 undo
```

## 3. What each step does (manual commands)

| Step | Command | Undo |
|---|---|---|
| Allow APK installs (blocked by the firmware by default) | `adb shell setprop persist.ly.app.install true` | `adb shell setprop persist.ly.app.install false` |
| Install the launcher | `adb install -r AutoLauncher.apk` | `adb uninstall pl.kakaki.autolauncher` |
| Home screen | `adb shell cmd role add-role-holder android.app.role.HOME pl.kakaki.autolauncher 0` | `adb shell cmd role add-role-holder android.app.role.HOME com.android.launcher3 0` |
| Disable the vendor launcher (the firmware force-starts it at boot and on Home) | `adb shell pm disable-user --user 0 com.android.launcher3` | `adb shell pm enable com.android.launcher3` |
| Time zone (factory default may be Africa/Blantyre → clock off by an hour) | `adb shell setprop persist.sys.timezone Europe/Berlin` | the same command with the previous value |
| Faster animations | `adb shell settings put global window_animation_scale 0.5` (also `transition_animation_scale`, `animator_duration_scale`) | value `1.0` |
| Disable unneeded apps | `adb shell pm disable-user --user 0 <package>` | `adb shell pm enable <package>` |

Packages disabled by `debloat`: `com.cartizan.appstore` (vendor app store),
`com.android.bips`, `com.android.printservice.recommendation` (printing),
`com.nst.iptvsmarterstvbox` (preinstalled IPTV player).

## 4. Good to know

- **USB cable = CarPlay.** After setup, set adb back to Wi-Fi (`persist.ly.adb.config wifi`),
  otherwise the box won't connect to the car.
- **Home Assistant app widgets don't work** — Allwinner's background manager (AWBMS)
  blocks their broadcasts, and changing the whitelist requires root. Hence the launcher's own HA tiles.
- **Gate on arrival** needs the Wi-Fi name, which Android reveals only with location permission
  (`tools/ottocast.sh … install` grants it).
- **Music bar and HA notifications** need notification access:
  `adb shell cmd notification allow_listener pl.kakaki.autolauncher/.NotifService`
  (undo: `disallow_listener`).
- **The system recents button does nothing** (it belongs to the disabled Launcher3) — use the launcher's
  recent-apps button; it needs `adb shell appops set pl.kakaki.autolauncher GET_USAGE_STATS allow`.
- **Before a factory reset or a new box** save your settings: `tools/backup.sh export` (then `import`).
- **If something goes wrong** and the box has no home screen: `tools/ottocast.sh <IP> undo`
  or manually `adb shell pm enable com.android.launcher3`.
