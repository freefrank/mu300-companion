# Changelog

## 0.7.2 - 2026-12-23

- The app reaches the device while a VPN takes all of the phone's traffic (Clash and the like), once it has signed in
  with "Use HTTPS": the device's known certificate is checked before the password is sent.
- The app reaches a device that shares its own subnet over Tailscale, also with the phone away from its Wi-Fi.
- When a VPN is in the way, the app says so and how to fix it, instead of "cannot be reached".

## 0.7.1 - 2026-12-18

- The app reaches the device while a VPN such as Tailscale is on, as long as the VPN leaves the local network alone.
  It failed with "Binding socket to network failed: EPERM".

## 0.7.0 - 2026-12-18

- Bands and cells on SIM2: the 5G bands and cells can be locked where the system on the device supports it. The app
  finds out by itself, without changing anything on the modem; the LTE locks and the reset of every lock stay off there.
- Where the device's system cannot lock on SIM2, the page says that it is the system.
- A U30 Air with no LTE lock no longer shows its eight LTE bands as locked.

## 0.6.0 - 2026-12-18

- Bands and cells, a new page under Control > Cellular: choose the 5G and LTE bands the modem may use, lock it to one
  of the cells it receives, or put every lock back to automatic with one button. Each change asks first and is followed
  until the modem has taken it; a band lock that would exclude a locked cell says so.
- Band recommendation on the same page: the 5G and LTE bands the modem receives with their signal averaged over the last
  minute, and the widest carriers among those with a good enough signal, to lock with one tap.
- Hotspot band: switch the Wi-Fi between 2.4 and 5 GHz under Control > Wi-Fi. The channel and width are set to match the
  band and the country, never a DFS channel.

## 0.5.1 - 2026-12-15

- Widget laid out for its real size instead of the nearest of a few fixed sizes. The rates are as big as the width
  allows; the header, numbers and footer grow with the height; the numbers never get as big as the rates. No more
  bands of empty space between the rows.
- Widget rows line up on both edges: download on the left and upload on the right, the first number on the left edge
  and the last on the right, with even gaps between them. Margins are the same on all four sides.
- Widget text that does not fit is left out rather than cut: the band, the operator, the billing cycle or its cap.

## 0.5.0 - 2026-12-15

- Widget redesigned. Each size has a layout of its own (2x1, 4x1, 2x2, 3x2, 4x2 and larger), filling the widget
  instead of a block centered in empty space. Before, the battery, billing cycle and RSRP never appeared, because the
  widget only ever saw three sizes.
- Widget rates as a big number with a small unit ("766 B/s", "1.6 KB/s"); signal bars, arrows and the charging mark as
  icons; the time of the values in the header and a larger refresh target; the SoC temperature labeled and marked amber
  or red near thermal-guard's alarm, a low battery likewise; download and upload in two colors. The widget picker's
  preview matches the widget.
- Temperatures: one card, the same on Status and under Control > Power, with SoC, CPU, modem, board and the battery,
  and the hottest zone in its title; each reading amber from 75 °C (battery 45 °C) and red at 85 °C (battery 50 °C).
  The battery temperature (`power_get`) is now read on Status too, every 20 s while the app is open.
- Status: temperatures and battery come before the client list, which shows three clients and folds the rest under
  "More". Operator names in capitals are shown in title case.
- The top bar says "Offline" with the time of the last reading when the gateway cannot be reached, instead of old
  rates and signal.
- The password field's show/hide button has a label for screen readers. "Modem" reads 基带 in Chinese.

## 0.4.0 - 2026-12-11

- Control: reorganized. Mobile data, hotspot, roaming and radio are quick tiles on top; the rest is split into four
  tabs (Cellular, Wi-Fi, Power, Device), each about one screen long, opening at its top.
- The Cooling card is gone as a card of its own: the temperatures and the "Cool down" preset lead Power, the
  network mode and EN-DC moved to Cellular, Wi-Fi idle to Wi-Fi. The charge limit, shown twice before, is one row of
  chips, with an "Other" chip for any limit from 0 to 100 %. CPU profile and low latency share one card.
- SIM: the card in use and the next boot's card are chips; the selected one is always readable.
- Numbers (TTL, Wi-Fi idle, billing day, cap, warning) open a dialog with the old value selected, instead of a text
  field and a Save button each; the keyboard's Done saves. TTL has an Off button there.
- The section you were in stays selected when you come back from another tab.
- Status: the rarer rows of the Cellular and System cards (RSRQ/SINR, PCI/ARFCN, addresses, APN, kernel...) fold
  under "More".
- Shorter texts, a gap between a switch and its text, and a smooth refresh slider in Settings.

## 0.3.0 - 2026-12-11

- Control: a SIM card on devices with a SIM choice. It shows the card in use and the card for the next boot, and has
  upstream's Dual SIM controls through `sim_get` / `sim_set`: hot switching on or off, a live switch to the other card
  (U30 Air on OpenWrt; confirmed first, then followed until the device reports how it ended: switched, back on the
  previous card, staying without data, or failed), and the card for the next boot. Why the last boot went back to SIM1,
  and SIM2's first-data countdown, are shown as the panel shows them.

## 0.2.0 - 2026-11-28

- Control: a Cooling card for a U30 Air that runs hot. SoC, modem and battery temperatures (the battery's from
  `power_get`) with the charging state, marked near thermal-guard's alarm (SoC 85 °C, battery 50 °C); what helps most,
  in order; network mode (automatic, automatic without 2G, 4G only, 5G SA, 5G NSA) and EN-DC through `lock_set`,
  confirmed first and followed through `lock_job` and `lock_get` until the modem shows the change, with the backend's
  refusal (SIM2, dual-SIM switching) or the job's error shown; charge limit, CPU low latency and Wi-Fi idle time; a
  "Cool down" preset (CPU power saving, charge limit 80 % unless it is lower already, low latency off) that leaves the
  network mode alone. A note says the Wi-Fi transmit power cannot be lowered on this driver.

Unit-tested and tried on an Android 14 emulator against the simulated gateway with a faked lock job; not yet tried on
a real U30 Air.

## 0.1.0 - 2026-11-28

First version, a pre-release: unit-tested and tried on an Android 14 emulator against a simulated gateway; not
yet tried on a real device.

- Gateway detection: default-route gateways of Wi-Fi, USB and Ethernet, plus 192.168.77.1 / .78.1 / .79.1,
  fingerprinted by the MU300 panel's `home.js`.
- Login through rpcd `session.login` on `/ubus`, with LuCI's form login as a fallback; automatic re-login.
- Status: live rates with a graph and in the top bar of every tab, data usage and cap, Wi-Fi clients, temperatures, cell, WAN, system, battery.
- Control: mobile data, hotspot, roaming, radio, hotspot name and password, CPU and power profiles, charge limit,
  TTL, TCP congestion control, data plan, LEDs, modem reset, reboot, power off, link to the full web panel.
- Home-screen widget (Glance) with background refresh, tap to refresh and an offline state.
- Light / dark / system theme, Material You colors; English, Simplified Chinese and Turkish, per-app language.
- Password encrypted with an Android Keystore key; optional HTTPS with trust on first use.
- GitHub Actions: tests, lint, debug and release APKs on every push; tagged releases with `SHA256SUMS`;
  release signing from repository secrets.

Known issue (upstream): the panel backend's check of power values (`[a-z0-9]{1,5}`) refuses the profiles
"Plugged in" and "On battery"; the official web panel fails the same way. The app shows the refusal.
