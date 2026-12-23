# MU300 助手（Android）

[English](README.md)

为 [mu300-linux](https://github.com/dikeckaan/mu300-linux) 项目的 **`openwrt-luci`** 系统（ZTE F50 / MU300、U30 Air、V50
上的 MU300 控制面板）做的 Android 应用和桌面 widget。

## 功能

* **自动找网关。** 读取手机 Wi-Fi、USB、以太网的默认网关，再试项目给各型号的地址（F50 `192.168.77.1`、U30 Air `.78.1`、
  V50 `.79.1`）。只有能返回面板自己的 `home.js` 的地址才算 MU300 面板，也只有这样的地址会被自动填入。每次登录前（包括 widget 的登录）
  都会再检查这个文件，所以地址被别的设备占用时密码不会发给它。
* **和 LuCI 一样登录。** 优先用 `/ubus` 上的 rpcd `session.login`；镜像没有 `/ubus` 时改用 LuCI 表单登录和 `sysauth` cookie。
  会话过期会自动重登。
* **实时状态：** 每秒的上下行网速（经 `mu300rates` 读 `/proc/net/dev`，在手机上计时）和 60 秒曲线（每个页面的顶栏也显示）；今日和本计费周期流量
  及上限；Wi-Fi 客户端（名称、地址、信号、速率、连接时长）；温度；小区信息（5G SA/NSA 或
  LTE、频段、RSRP/RSRQ/SINR、运营商）；WAN 地址、CPU 和内存；U30 Air 的电池。连不上网关时顶栏会标出离线和上次读数的时间。
* **温度**：状态页和“控制 > 电源与温度”用同一张卡片：SoC、CPU、基带、主板，U30 Air 还有电池温度（来自 `power_get`，
  应用打开时每 20 秒读一次），卡片标题右侧显示最高温区。读数从 75 °C（电池 45 °C）起标琥珀色，到 thermal-guard
  报警线（85 °C，电池 50 °C）标红。
* **控制：** 顶部四个快捷开关（移动数据、热点、数据漫游、射频）；下面分成四个标签页，每页大约一屏：
  * **蜂窝网络：** 网络模式（自动、自动不含 2G、仅 4G、5G SA、5G NSA）和 EN-DC，每次更改都先确认，并一直跟到基带读回
    新状态；当前使用的 SIM 卡和下次开机用的卡，热切换开关，不重启切到另一张卡（U30 Air）并跟到设备报告结果，上次开机
    为什么退回了 SIM1；TTL 和 TCP 拥塞控制。
  * **频段与小区**（蜂窝网络下的子页）：选择基带可用的 5G 和 LTE 频段；锁定到当前能收到的某个小区；一键把所有锁定恢复
    为自动。能收到的 5G 和 LTE 频段按最近一分钟的平均信号列出，并给出推荐：在信号够用的频段里选载波最宽的一档（n41、n77、
    n78、n79 优先，其次中频，最后低频）。确认之前不会锁定任何东西。SIM2 只能锁定 5G 频段和小区，并且需要设备的系统支持
    （[mu300-linux#460](https://github.com/dikeckaan/mu300-linux/pull/460)）。
  * **Wi-Fi：** 热点频段（2.4 或 5 GHz）、名称和密码；无人连接多久后关闭 Wi-Fi。
  * **电源与温度：** 温度和充电状态；“一键降温”（CPU 省电、充电上限 80 %，原本更低则不动，关闭低延迟），不会改动网络模式；电源模式和充电上限；
    CPU 模式和低延迟。
  * **设备：** 计费起始日、月上限、提醒和断网；指示灯；完整 Web 面板；重置调制解调器、重启、关机。

  可能断开手机自身连接的操作会先确认。数值在对话框里修改。
* **Widget**（Glance，可调大小），按实际尺寸排版：一格高时一行显示信号、网速和 SoC 温度；更高时显示网络、按宽度放大的网速、
  客户端数、电量和 SoC，空间够时再加频段、数据时间、今日流量、本周期流量和 RSRP。后台每 15 分钟以上刷新一次（WorkManager），
  点刷新图标立即刷新，应用打开时每 15 秒跟随更新。不在网关网络里时保留上次数据并标记离线。
* **明亮 / 黑暗模式**（跟随系统、明亮或黑暗；Android 12+ 支持动态取色）和**多语言**：English、简体中文、Türkçe，
  可在应用内单独选择语言。

## 要求

* 设备运行 `openwrt-luci`（带 MU300 控制面板的系统）。普通 OpenWrt 和 Ubuntu（Cockpit）没有 `mu300dash` 后端，
  登录时会提示。
* Android 8.0（API 26）及以上。
* Web 界面的 root 密码。

## 安全

* 密码只存在手机上，用 Android Keystore 里的 AES-GCM 密钥加密（widget 要自己登录，所以必须保存）。
* 面板默认在设备局域网上走明文 HTTP，所以允许明文。勾选**使用 HTTPS** 时，首次登录信任设备的自签名证书并记下 SHA-256，
  之后换了证书会拒绝连接；在设置里"忘记证书"可重置。
* 访问网关的请求走网关所在网段的那张网络，每次建立连接时重新查找。网关是私有地址而手机上没有这样的网络时，
  请求直接失败，不会改走移动数据。
* 手机开着 VPN 时，明文 HTTP 只在 VPN 有专门通往网关网段的路由时才走 VPN（Tailscale 子网路由）。接管全部流量的 VPN
  （Clash 等）需要勾选**使用 HTTPS**：先关掉 VPN 登录一次，之后每次都先核对记下的证书再发送密码。
* 登录被拒绝不会删除保存的密码，只有"退出登录"会。

## 构建

需要 JDK 17 或 21 和 Android SDK（platform 34、build-tools 34）。

```sh
./gradlew testDebugUnitTest assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease                     # 已混淆，未配置签名时用 debug 密钥签名
```

在 Windows 上构建目录放在 `%LOCALAPPDATA%\mu300-companion-build`（源码在同步盘里）；可用 `MU300_BUILD_DIR` 覆盖，
CI（设置了 `CI`）仍用默认的 `build/`。

## 下载与 CI

GitHub Actions（`.github/workflows/build.yml`）在每次 push 和 pull request 时运行单元测试和 lint，并构建 debug 与
release APK，APK 在该次运行的 artifacts 里。推送 `vX.Y.Z` 标签还会发布 Release，附带两个 APK 和 `SHA256SUMS`，说明取自
`CHANGELOG.md` 中对应版本的条目：[Releases](https://github.com/freefrank/mu300-companion/releases)。

仓库配置了 `RELEASE_KEYSTORE_BASE64`（keystore 的 base64）、`RELEASE_KEYSTORE_PASSWORD`、`RELEASE_KEY_ALIAS` 和
`RELEASE_KEY_PASSWORD` 这几个 secret 时，release APK 用固定密钥签名。没有它们时每次运行都用临时 debug 密钥签名，
这样的两个版本不能覆盖安装，需要先卸载。

## 和设备的通信

| 显示内容 | ubus 调用 |
|---|---|
| 状态快照（系统、Wi-Fi、客户端、温度、WAN、流量摘要、小区） | `mu300dash status` |
| 实时网速 | `mu300rates netdev`（`/proc/net/dev`） |
| 开关、重启、重置调制解调器 | `mu300dash act {op, arg}` |
| CPU / 电源 / TTL / TCP / 指示灯 / 流量套餐 | `mu300dash cpu_get/cpu_set`、`power_get/power_set`、`ttl_*`、`tcp_*`、`led_*`、`traffic_*` |
| 热点频段、名称和密码 | `uci get/set/delete/commit wireless`，然后 `network reload` |
| 网络模式、EN-DC、频段和小区锁定 | `mu300dash lock_get`、`lock_set {kind, val}`，再轮询 `lock_job {id}` 直到结束 |
| 所有锁定恢复自动 | `mu300dash lock_set {kind: reset, val: auto}`，再轮询 `lock_get` 直到结束 |
| 电池温度、Wi-Fi 空闲关闭 | `mu300dash power_get`（`battery.temp`，单位 0.1 °C）、`power_set` |
| CPU 低延迟 | `mu300dash cpu_tune {op: lowlatency, state}` |
| 当前 SIM、热切换、切卡、下次开机的卡 | `mu300dash sim_get`、`sim_set {op: hot\|switch\|default, value}`，再轮询 `sim_get` 直到切换结束 |

`mu300dash` 的方法和参数校验都来自上游仓库的 `openwrt/luci-app-mu300`；应用不会向它发送面板页面本身不会发的东西。热点频段没有
对应的 `mu300dash` 方法：应用写入的 `wireless` 选项与设备自带的 `mu300-wifi-band` 相同，信道也取自同样的列表（从不用 DFS 信道）。

## 状态

0.7.1（预发布）。已通过单元测试（解析器、网速计算、对假 rpcd 的 ubus 客户端），并在 Android 14
模拟器上对模拟网关试过（登录、实时状态、开关、明暗主题、语言）。widget 在 Pixel 桌面上放置查看过：深色下 4×1、2×2、
3×2、4×2，浅色下 4×1、4×2，并用显示密度覆盖看了 230 和 270 dp 宽的效果，在线、离线和刷新中三种状态。尚未在真机上验证。

降温卡片（0.2.0 新增）已有单元测试（解析，以及对假 rpcd 的锁定更改流程，任务依次经过 queued、running、done 和 error），
并在 Android 14 模拟器上对模拟网关试过，锁定任务是模拟的。尚未在真实的 U30 Air 上验证。

SIM 卡片（0.3.0 新增）已有单元测试（解析 U30 Air 和 F50 的状态，以及对假 rpcd 的切卡流程），并在 Android 14
模拟器上对模拟网关试过。尚未在真实的 U30 Air 上验证。

控制页的新布局（0.4.0）在 Android 14 模拟器上对模拟网关试过：每个标签页、快捷开关、选项、数值对话框、确认框和切卡。

频段与小区、热点频段（0.6.0 新增）已有单元测试（解析、推荐、热点信道，以及对假 rpcd 的更改流程），并在 Android 14 模拟器上
对模拟网关试过：频段锁定、小区锁定、恢复自动和热点频段切换。尚未在真机上验证。
