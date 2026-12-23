# MU300 Companion (Android)

[简体中文](README.zh-CN.md)

An Android app and home-screen widget for the [mu300-linux](https://github.com/dikeckaan/mu300-linux) project's
**`openwrt-luci`** system: the MU300 control panel on a ZTE F50 / MU300, U30 Air or V50.

## What it does

* **Finds the gateway by itself.** It reads the default-route gateway of the phone's Wi-Fi, USB and Ethernet
  networks and also tries the project's addresses (F50 `192.168.77.1`, U30 Air `.78.1`, V50 `.79.1`). A candidate counts
  as an MU300 panel only when it serves the panel's own `home.js`, and only such a panel is filled in by itself. The
  same file is checked again before every login (also the widget's), so the password does not go to another box that
  took the address.
* **Logs in like LuCI does.** rpcd `session.login` on `/ubus`, or LuCI's form login with its `sysauth` cookie on an
  image without `/ubus`. An expired session is renewed on its own.
* **Live status:** download and upload rates every second (from `/proc/net/dev` through `mu300rates`, timed on the phone)
  with a 60-second graph (also in the top bar on every tab), data used today and in the billing cycle against the cap, Wi-Fi clients (name, address,
  signal, link rates, connected time), temperatures, the cell (5G SA/NSA or LTE, band,
  RSRP/RSRQ/SINR, operator), WAN address, CPU and memory, battery on the U30 Air. When the gateway cannot be reached,
  the top bar says so, with the time of the last reading.
* **Temperatures**, the same card on Status and under Control > Power: SoC, CPU, modem, board and, on the U30 Air, the
  battery (from `power_get`, read every 20 s while the app is open), with the hottest zone in the card's title. A
  reading is amber from 75 °C (battery 45 °C) and red at thermal-guard's alarm (85 °C, battery 50 °C).
* **Control:** four quick tiles on top (mobile data, hotspot, data roaming, radio); below them four sections, each
  about one screen long:
  * **Cellular:** the network mode (automatic, automatic without 2G, 4G only, 5G SA, 5G NSA) and EN-DC, each confirmed
    and followed until the modem shows the change; the SIM card in use and the one for the next boot, with hot
    switching and a live switch to the other card (U30 Air), followed until the device says how it ended, and why the
    last boot went back to SIM1; TTL and TCP congestion control.
  * **Bands and cells** (a page of its own under Cellular): the 5G and LTE bands the modem may use; a lock to one of
    the cells it receives; one button that puts every lock back to automatic. The 5G and LTE bands it receives are
    listed by signal, averaged over the last minute, with a recommendation: the widest carriers (n41, n77, n78 and n79
    before mid bands before low bands) whose signal is good enough. Nothing is locked until you confirm it.
    On SIM2 only the 5G bands and cells can be locked, and only where the device's system supports it
    ([mu300-linux#460](https://github.com/dikeckaan/mu300-linux/pull/460)).
  * **Wi-Fi:** the hotspot's band (2.4 or 5 GHz), name and password; how long the Wi-Fi stays on with no one connected.
  * **Power:** the temperatures with the charging state, and a "Cool down" preset (CPU power saving, charge limit 80 % unless it is lower
    already, low latency off) that never touches the network mode; power profile and charge limit; CPU profile and
    low latency.
  * **Device:** billing day, monthly cap, warning and cut-off; the LEDs; the full web panel; modem reset, reboot and
    power off.

  Switches that can cut the phone's own link ask first. Numbers are edited in a dialog.
* **Widget** (Glance, resizable), laid out for its real size: one line (signal, rates, SoC temperature) when it is
  one cell high, else the network, the rates as big as the width allows, clients, battery and SoC, and as room allows
  the band, the time of the values, data today, the billing cycle and RSRP. It refreshes in the
  background every 15 minutes or more (WorkManager), at once from its refresh icon, and every 15 s while the app is open.
  Off the gateway's network it keeps the last values and says it is offline.
* **Light and dark** (system, light or dark; Material You colors on Android 12+), and **languages**: English,
  简体中文, Türkçe, with a per-app language choice.

## Requirements

* The device runs `openwrt-luci` (the system with the MU300 control panel). Plain OpenWrt and Ubuntu (Cockpit)
  have no `mu300dash` backend; the app says so at login.
* Android 8.0 (API 26) or later.
* The root password of the web interface.

## Security

* The password is kept only on the phone, encrypted with an AES-GCM key in the Android Keystore (the widget logs in on
  its own, so it has to be kept).
* The panel is plain HTTP on the device's LAN by default, so cleartext is allowed. With **Use HTTPS** the device's
  self-signed certificate is trusted at the first login (its SHA-256 is kept) and every other certificate is refused
  later; "Forget certificate" in Settings resets that.
* Requests to the gateway go out on the network whose address range holds it, looked up for every connection. A
  private gateway address with no such network fails at once instead of being tried over mobile data.
* With a VPN on, plain HTTP goes through it only where the VPN has a route to the gateway's own subnet (a Tailscale subnet
  router). A VPN that takes all traffic (Clash and the like) needs **Use HTTPS**: sign in once with the VPN off, and
  from then on the known certificate is checked before the password is sent.
* A refused login never deletes the saved password; only "Log out" does.

## Build

JDK 17 or 21 and the Android SDK (platform 34, build-tools 34).

```sh
./gradlew testDebugUnitTest assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease                     # minified, signed with the debug key unless you add your own
```

On Windows the build directory goes to `%LOCALAPPDATA%\mu300-companion-build` (the source tree sits in a synced folder);
`MU300_BUILD_DIR` overrides it and CI (`CI` set) keeps the usual `build/`.

## Download and CI

GitHub Actions (`.github/workflows/build.yml`) runs the unit tests and lint and builds the debug and release APKs on
every push and pull request; the APKs are in the run's artifacts. A tag `vX.Y.Z` also publishes a release with both
APKs and `SHA256SUMS`, its notes taken from the matching entry in `CHANGELOG.md`:
[Releases](https://github.com/freefrank/mu300-companion/releases).

Release APKs are signed with a fixed key when the repository has the secrets `RELEASE_KEYSTORE_BASE64` (the keystore,
base64), `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD`. Without them each run signs with a
throwaway debug key, and Android will not install one such build over another: uninstall first.

## How it talks to the device

| Shown | ubus call |
|---|---|
| Status snapshot (system, Wi-Fi, clients, temperatures, WAN, data usage summary, cell) | `mu300dash status` |
| Live rates | `mu300rates netdev` (`/proc/net/dev`) |
| Switches, reboot, modem reset | `mu300dash act {op, arg}` |
| CPU / power / TTL / TCP / LEDs / data plan | `mu300dash cpu_get/cpu_set`, `power_get/power_set`, `ttl_*`, `tcp_*`, `led_*`, `traffic_*` |
| Hotspot band, name and password | `uci get/set/delete/commit wireless`, then `network reload` |
| Network mode, EN-DC, band and cell locks | `mu300dash lock_get`, `lock_set {kind, val}`, then `lock_job {id}` until done |
| All locks back to automatic | `mu300dash lock_set {kind: reset, val: auto}`, then `lock_get` until it has ended |
| Battery temperature, Wi-Fi idle | `mu300dash power_get` (`battery.temp`, tenths of a degree), `power_set` |
| CPU low latency | `mu300dash cpu_tune {op: lowlatency, state}` |
| SIM in use, hot switching, live switch, next boot's card | `mu300dash sim_get`, `sim_set {op: hot\|switch\|default, value}`, then `sim_get` until the switch has ended |

The `mu300dash` methods and their parameter checks are those of `openwrt/luci-app-mu300` in the upstream repository; the
app sends them nothing the panel's own pages would not. The hotspot's band has no `mu300dash` method: the app writes the
same `wireless` options as the device's own `mu300-wifi-band`, with a channel from the same lists (never a DFS one).

## Status

0.7.1 (pre-release). Unit-tested (parser, rate meter, ubus client against a fake rpcd) and
tried on an Android 14 emulator against a simulated gateway (login, live status, switches, light/dark,
languages). The widget was placed on the Pixel launcher at 4x1, 2x2, 3x2 and 4x2 (dark), 4x1 and 4x2
(light), and at 230 and 270 dp widths through a display density override, online, offline and refreshing. Not yet
tried on a real device.

The Cooling card (new in 0.2.0) is unit-tested (its parsing, and the lock change against a fake rpcd whose job runs
through queued, running, done and error) and was tried on an Android 14 emulator against the simulated gateway with a
faked lock job. It has not been tried on a real U30 Air.

The SIM card (new in 0.3.0) is unit-tested (its parsing of the U30 Air's and the F50's status, and a live switch
against a fake rpcd) and was tried on an Android 14 emulator against a simulated gateway. It has not been tried on a
real U30 Air.

The Control tab's layout (new in 0.4.0) was tried on an Android 14 emulator against a simulated gateway: every section,
a quick tile, chips, a number dialog, a confirm dialog and a live SIM switch.

Bands and cells and the hotspot's band (new in 0.6.0) are unit-tested (the parsing, the recommendation, the hotspot's
channels, and the changes against a fake rpcd) and were tried on an Android 14 emulator against a simulated gateway:
band locks, a cell lock, the reset and the hotspot's band. They have not been tried on a real device.
