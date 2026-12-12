# Ratatoskr

**English** · [Português](README.pt-BR.md)

Android app that turns your phone into a trackpad for your computer. It has three routes,
in this order of preference, and switches on its own when one appears or drops:

1. **USB cable**: the fastest. Needs Ratatoskr installed on the computer (Linux).
2. **Bluetooth**: the phone becomes a regular Bluetooth mouse (HID profile,
   `BluetoothHidDevice` API). Nothing to install on Windows or Linux.
3. **Wi-Fi**: over the local network or Tailscale, also with Ratatoskr on the computer.

On the computer, Ratatoskr creates a virtual mouse and keyboard through uinput, and has
a window showing the status, pairing and anything left to set up.

- Android 9 or newer, always in landscape.
- Bluetooth depends on the phone maker leaving `BluetoothHidDevice` enabled. The
  **Diagnostics** screen tells whether your phone allows it.
- The app and the Linux window follow the system language: English or Portuguese.

<p>
  <img src="docs/prints/en/phone-trackpad.png" width="49%" alt="Trackpad on the phone, connected by cable">
  <img src="docs/prints/en/phone-settings.png" width="49%" alt="Pointer settings on the phone">
</p>
<p>
  <img src="docs/prints/en/pc-window.png" width="49%" alt="Ratatoskr window on Linux">
  <img src="docs/prints/en/pc-pairing.png" width="49%" alt="Pairing request in the Ratatoskr window">
</p>

## Build

Needs JDK 17+ and the Android SDK (platform 36). The SDK path goes in
`local.properties` (`sdk.dir=...`).

```sh
./gradlew assembleDebug          # test APK
./gradlew assembleRelease        # optimized APK (R8), signed with the debug key
./gradlew testDebugUnitTest      # unit tests
```

APKs end up in `app/build/outputs/apk/debug/` and `app/build/outputs/apk/release/`.
The release build is much smoother than the debug one.

## Install

With the phone on the cable and USB debugging on:

```sh
adb install -r app/build/outputs/apk/release/app-release.apk
```

The package is `app.ratatoskr`. If you had the old version (`app.trackpad`), remove it:

```sh
adb uninstall app.trackpad
```

On first launch the app asks for Bluetooth (nearby devices) and notification
permissions. Notifications are optional: without them the app works, it just does not
show the connection notice.

## Ratatoskr on the computer (Linux)

```sh
./linux/install.sh
```

Installs the program in `~/.local/share/ratatoskr`, the `~/.local/bin/ratatoskr`
command, the `ratatoskr` user service (systemd) and the **Ratatoskr** entry in the app
menu. It removes the old version (`trackpad-helper`) and keeps phones already paired.

Whatever needs root is done in one go, with a password prompt (pkexec), and only if
missing:

- a udev rule so your user can use `/dev/uinput` and phones on USB;
- loading the `uinput` module at boot;
- with ufw active, allowing UDP port 47822 only from the local network and `tailscale0`.

The Ratatoskr window shows these checks and has a **Fix** button. It also opens by
itself when a phone asks to pair.

### Cable

Plug the phone into USB with the app open. Two ways, picked automatically:

- **USB debugging authorized**: Ratatoskr uses `adb reverse` (TCP 47824). It changes
  nothing in the phone's USB mode. It looks for `adb` in PATH and in `~/android-sdk`.
- **No debugging**: Ratatoskr puts the phone in USB accessory mode (Android Open
  Accessory). Android asks whether to open Ratatoskr; tick "always".

### Pair

1. On the phone: the computer shows up in the list as "not paired" (over the cable or
   the network). Tap **Pair**.
2. The Ratatoskr window opens on the computer with a 6-digit code. If it matches the
   phone's, click **Codes match** and tap the same button on the phone.

Pairing uses a Diffie-Hellman key exchange; the code confirms nobody in the middle
swapped the keys. After that, every packet is signed (HMAC-SHA256) and numbered, so
someone else on the network cannot move your mouse or replay recorded packets. The
content is not encrypted (it is mouse movement and a few shortcuts).

The computer reports its Bluetooth address, so the app merges cable, Bluetooth and
Wi-Fi for the same PC into one line, and the shortcut profile applies to all three.

### How it works

The app recognizes gestures the same way as in Bluetooth mode and sends the same HID
reports: over UDP on Wi-Fi, with a 2-byte length prefix on the cable. The program turns
them into Linux events, with high-resolution scrolling (`REL_WHEEL_HI_RES`). On Wi-Fi,
button and key changes are sent twice; on every route the app sends the current state
once per second, so a lost packet never leaves a button stuck. If the phone goes quiet
for 5 seconds, the program releases everything.

```sh
systemctl --user status ratatoskr
journalctl --user -u ratatoskr -f
```

On Hyprland, the devices show up in `hyprctl devices` as `ratatoskr-mouse` and
`ratatoskr-keyboard`; you can tune just them in a `device { ... }` block (see below).

The plan for a "native touchpad" mode (the system's own gestures) is in
`docs/precision-touchpad-plan.md`.

## Pair on Windows

1. On the phone: open the app and tap **Pair new computer**. Allow the phone to be
   visible (2 minutes).
2. On Windows: Settings > Bluetooth & devices > Add device > Bluetooth.
3. Pick the phone (it shows up with the phone's name) and confirm the code on both
   sides.
4. The app connects by itself right after pairing. If it does not, tap **Connect** in
   the list.
5. In the list, choose the **Windows** profile for that computer (it changes the
   three-finger gesture shortcuts).

## Pair on Arch Linux

Install and enable bluez:

```sh
sudo pacman -S bluez bluez-utils
sudo systemctl enable --now bluetooth
```

On the phone, tap **Pair new computer**. On the computer:

```sh
bluetoothctl
[bluetooth]# power on
[bluetooth]# agent on
[bluetooth]# default-agent
[bluetooth]# scan on
# wait for the phone: Device XX:XX:XX:XX:XX:XX Phone-name
[bluetooth]# pair XX:XX:XX:XX:XX:XX
[bluetooth]# trust XX:XX:XX:XX:XX:XX
[bluetooth]# connect XX:XX:XX:XX:XX:XX
[bluetooth]# scan off
```

`trust` matters: without it bluez may refuse the automatic reconnection the app makes
when it opens.

After that, just open the app: it reconnects to the last computer.

### Hyprland shortcuts

Hyprland has no default keyboard shortcuts for switching workspaces. The app's
"Hyprland" suggestion sends `Ctrl+Super+→` (three fingers left) and `Ctrl+Super+←`
(three fingers right). For them to work, add to `hyprland.conf`:

```ini
bind = SUPER CTRL, right, workspace, e+1
bind = SUPER CTRL, left, workspace, e-1
```

Up and down are left empty; pick another shortcut in the app and add the matching
`bind`, if you want.

## Slow pointer or odd scrolling on Linux

The app sends relative movement, like any mouse (on every route). The final speed is up
to libinput (and the compositor).

**Pointer too slow or too fast**: first adjust the speed in the app (Settings >
Pointer). If it is still off, change libinput acceleration just for this device. On
Hyprland:

```sh
hyprctl devices     # Bluetooth: phone name; cable and Wi-Fi: ratatoskr-mouse
```

```ini
device {
    name = device-name-shown-by-hyprctl
    sensitivity = 0.0
    accel_profile = flat
}
```

With `accel_profile = flat`, the only acceleration is the app's, which is the adjustable
curve.

**Jumpy scrolling**: the app uses the Resolution Multiplier for smooth scrolling (kernel
5.0 or newer). Check Diagnostics > "Smooth scrolling". If it says "Off", the computer
did not enable the multiplier and scrolling goes in whole notches. To see what arrives:

```sh
sudo libinput debug-events
```

With smooth scrolling on, `POINTER_SCROLL_WHEEL` events arrive in fractions of a notch.
Without it, each event is a whole notch (15 degrees).

**Inverted or doubly inverted scrolling**: natural scrolling is done in the app
(Settings > Scrolling). Leave the compositor's `natural_scroll` off for this device,
otherwise the two inversions cancel out.

## Gestures

| Gesture | Action |
| --- | --- |
| One finger dragging | Moves the pointer |
| One-finger tap | Left click |
| Two-finger tap | Right click |
| Three-finger tap | Middle click |
| Double tap and hold | Drag (holds the left button until release) |
| Two fingers dragging | Vertical and horizontal scrolling, with inertia |
| Pinch | Zoom (Ctrl + wheel) |
| Three fingers up, down, left, right | Profile shortcuts |
| Hold an on-screen button and drag with another finger | Drag and drop |

Default Windows profile shortcuts: up `Win+Tab`, down `Win+D`, left `Ctrl+Win+→` (next
desktop), right `Ctrl+Win+←`. The Linux profile has suggestions for KDE, GNOME and
Hyprland, and each direction can be changed or turned off.

## Code layout

```
app/src/main/java/app/ratatoskr/
  core/            plain Kotlin, no Android (tested in app/src/test)
    gesture/       gesture recognition, acceleration curve, inertia
    hid/           HID descriptor, report building, fixed-rate aggregator
    shortcuts/     profiles and three-finger gesture shortcuts
    engine/        ties gestures, settings and reports together
    net/           protocol: pairing, packets, client, UDP and cable transports
  bt/              BluetoothHidDevice, fixed-rate sending, service, vibration
  net/             cable and Wi-Fi: discovery, pairing and session on Android
  data/            settings (DataStore)
  ui/              Compose screens
app/src/main/res/  values/ in English, values-pt/ in Portuguese
linux/ratatoskr/   the computer program (Python; the window uses GTK 4 and libadwaita)
linux/             service, menu entry and installer
docs/              plans for future versions
```

`NetEndToEndTest` runs the real computer program (with `--dry-run`) and talks to it
through the Kotlin client, over Wi-Fi and the cable: pairing, connection, reports, ping
and exit.

## HID descriptor

- Report 1, mouse: 3 buttons, 16-bit relative X/Y, vertical wheel (Wheel) and
  horizontal wheel (AC Pan), each with a Resolution Multiplier (feature, 1 to 12).
- Report 2, keyboard: modifiers + 6 keys, used only by the shortcuts.

Reports go out from their own thread at a fixed rate (100 per second by default,
adjustable in Advanced). Movement accumulates between sends, and clicks and keys go
through an ordered queue so that press and release never land in the same report.

The Inter font is in `app/src/main/res/font` under the SIL Open Font License
(`INTER-LICENSE.txt`).
