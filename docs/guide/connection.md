# Connecting Your Phone

Hole Console supports four ways to discover and reach DevTools endpoints: **Wireless Debugging ADB (Local & LAN/Hotspot)**, **USB OTG ADB (Another Android Device)**, **Shizuku**, and **Custom Debug Ports**.

If more than one discovery channel is ready, Hole Console automatically picks the most reliable option in this priority order:

1. **USB OTG ADB (Remote Device)** — automatically prioritized when an external Android device is connected over USB (no Wi-Fi required, works on Android 5–16)
2. **Wireless Debugging ADB (`adbd`)** — best choice for non-rooted Android 11–16 local or LAN/hotspot remote debugging
3. **Shizuku Root (UID 0)** — instant, pairing-free discovery on rooted phones
4. **Shizuku Shell (UID 2000)** — only works on environments with relaxed SELinux policies
5. **Custom Debug Ports** — works standalone or alongside either auto-discovery channel

---

## Method 1: No-Root Wireless Debugging ADB (Recommended)

Hole Console includes a built-in on-device ADB client (powered by `libadb-android`). It connects directly to `localabstract:<socket>` streams inside the `u:r:adbd:s0` context—no root, no laptop, and no extra helper binaries required.

### First-Time Wireless Pairing (Android 11+)

Most Android OEM ROMs immediately cancel the **Pair device with pairing code** dialog and invalidate the pairing code the moment you switch apps. Inspired by Shizuku, Hole Console provides **multiple stay-in-Settings pairing methods**:

1. Connect your phone to Wi-Fi (most Android devices require Wi-Fi to enable Wireless debugging).
2. In Hole Console’s **Monitor** (`监控`) tab, tap **Wireless Pair** (`无线配对`) to open the dedicated Pairing Center, then pick whichever method fits your device best:
   - **Notification Bar Direct Reply (Recommended, Shizuku-style)**: Tap **Start Notification Pairing & Open Settings**. Stay on Android’s **Developer options → Wireless debugging → Pair device with pairing code** dialog—Hole Console discovers the pairing port over mDNS in the background and pops up an inline **Enter pairing code** notification reply box. Even if mDNS is blocked on your network, you can reply with `port code` (e.g. `37123 123456`).
   - **Floating Pairing Overlay (Best for OEMs with restricted notifications)**: Grant **Display over other apps** and tap **Start Overlay & Open Settings**. A compact draggable, collapsible floating card appears right above Android’s pairing dialog with a focus-free built-in numeric keypad (never steals window focus or covers the pairing code with a full keyboard), auto-filled mDNS port, manual port editing, and a 1-tap system keyboard toggle.
   - **Quick Settings Tile & Manual / Split-Screen Form**: Add the **Wireless ADB Pairing** tile to Android Quick Settings to summon the floating window or notification search right from Settings, or use the manual form at the bottom of the Pairing Center for split-screen / LAN remote devices.
3. Once pairing succeeds, Hole Console automatically connects to Wireless Debugging ADB so you can return and start monitoring right away.

### Everyday Reconnecting

After you pair once, reconnecting takes a single tap:
1. Make sure **Wireless debugging** is switched on in Android settings.
2. Tap **Auto-connect ADB** (`自动连接 ADB`) in Hole Console—it automatically finds the active wireless ADB port over mDNS and connects.

### Cross-Device LAN / Hotspot Wireless Debugging (Cable-Free)

To debug Chrome or WebViews on another Android 11+ phone without a USB cable:
1. Connect both phones to the **same Wi-Fi network** (or connect the target phone to the host phone’s hotspot).
2. Enable **Developer options → Wireless debugging** on the target phone (and open **Pair device with pairing code** for first-time pairing).
3. In Hole Console, tap **LAN / Direct** (`局域网/直连`) or open **Wireless Pair** (`无线配对`). Hole Console automatically lists remote devices discovered via mDNS—tap a pairing service to enter its 6-digit code and auto-connect, or tap a connect service to connect immediately.

### Direct Port Connection

If you are on Android 10 or older (after running `adb tcpip 5555`), or if you want to connect directly to a specific IP and port:
1. Tap **LAN / Direct** (`局域网/直连`).
2. Enter the host address (default `127.0.0.1`) and port number (such as `5555` or the port shown on the Wireless debugging screen).
3. Tap **Manual Connect** (`手动连接`).

::: warning Why did Wireless ADB disconnect?
Switching Wi-Fi networks, toggling Wireless debugging off, or restarting your phone changes or closes the wireless debugging port. If endpoints stop refreshing, tap **Disconnect ADB** (`断开 ADB`) and then **Auto-connect ADB** (`自动连接 ADB`)—you do **not** need to pair again.
:::

---

## Method 2: USB OTG ADB (Debug Another Android Device Offline)

Hole Console includes a built-in pure-Kotlin USB Host ADB client so one Android phone can connect to another Android 5–16 phone, tablet, TV box, or head unit via a USB-C OTG adapter + data cable (or a data-capable USB-C to USB-C cable):

1. Enable **Developer options → USB debugging** on the **target device**.
2. Connect the two devices over USB (on OPPO / OnePlus / Realme / vivo host phones, enable **OTG connection** in Settings first; if a C-to-C cable only charges, switch the host phone’s USB preference to **Controlled by: This device** or use an OTG adapter).
3. In Hole Console’s **Monitor** (`监控`) tab under **USB OTG ADB**, tap **Connect USB** (`连接 USB`), grant Android’s USB permission dialog on the host phone, and tap **Allow USB debugging** on the target phone.
4. Once connected, Hole Console automatically discovers and injects scripts into Chrome / Edge / Brave / Samsung Internet / debuggable WebViews on the target device. You can also tap **Enable Remote 5555** (`开启对方 5555`) to activate `adb tcpip 5555` over USB and seamlessly switch to Wi-Fi debugging.

---

## Method 3: Shizuku (Best for Rooted Phones)

If your device is rooted and runs [Shizuku](https://shizuku.rikka.app/), you can skip wireless pairing altogether:

1. Start the Shizuku service with Root.
2. In Hole Console’s **Monitor** (`监控`) tab, tap **Authorize Shizuku** (`授权 Shizuku`) (or **Reconnect Shizuku** / `重连 Shizuku` if already granted).
3. Once the status shows **Connected · Root (UID 0)** (`已连接 · Root (UID 0) 直连就绪`), start auto-monitoring and every debuggable app appears automatically.

::: info Why Shizuku isn’t recommended on non-rooted phones
Without root on Android 11–15, Shizuku runs as `shell` (UID 2000 / `u:r:shell:s0`). Even when it can read `/proc/net/unix` to list sockets, Android’s SELinux rules typically block `shell` from calling `connectto` on an app’s `localabstract` socket. On non-rooted devices, use **Method 1: Wireless Debugging ADB** instead.
:::

---

## Method 3: Custom Debug Ports

Even without Wireless ADB or Shizuku, you can connect Hole Console to any endpoint speaking the Chrome DevTools HTTP/WebSocket protocol:

1. In the **Custom Debug Ports** (`自定义调试端口`) card on the **Monitor** (`监控`) tab, tap **Add Port** (`添加端口`).
2. Fill in:
   - **Label** (optional, e.g. `Desktop Chrome` or `Test Phone 9222`)
   - **Host** (default `127.0.0.1`, or a LAN IP address)
   - **CDP Port** (`1–65535`, commonly `9222`)
3. Toggle each custom port on or off individually, or delete it anytime.

Handy ways to use custom ports:
- **Debug desktop Chrome from your phone**: Launch Chrome on your computer with `--remote-debugging-port=9222`, then enter your computer’s LAN IP and port `9222` in Hole Console.
- **Pair with external port forwarders**: Forward a specific socket to a fixed local port and add it here.

Connected and ready? Learn how to protect sensitive apps in [Auto-Monitor & Filters](/guide/monitor-and-filters).
