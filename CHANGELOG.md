# Changelog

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
