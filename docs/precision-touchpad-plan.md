# Plan: native touchpad mode (Precision Touchpad)

**English** · [Português](precision-touchpad-plan.pt-BR.md)

Status: not implemented. This is the plan for a future version.

## Goal

Today the app recognizes gestures and sends the computer the result (movement, wheel,
clicks, shortcuts). In native touchpad mode, the app sends **the fingers** (the position
of each contact) and the computer does the rest, like a laptop touchpad:

- **Windows**: it becomes a Precision Touchpad. Native three- and four-finger gestures,
  the system's smooth scrolling, settings under Settings > Touchpad.
- **Linux**: `hid-multitouch` (Bluetooth) or a multitouch uinput device (Wi-Fi) makes
  libinput treat it as a touchpad. Tap to click, scrolling and Hyprland gestures
  (`gestures { workspace_swipe }`) work without keyboard shortcuts.

The current mode stays; the new one would be an option: "App gestures" or "Native
touchpad".

## HID descriptor changes (Bluetooth)

A new collection, replacing the mouse while the mode is on:

- Usage Page Digitizer (0x0D), Usage Touch Pad (0x05), Collection Application.
- Up to 5 "Finger" logical collections (0x22), each with: Confidence, Tip Switch,
  Contact Identifier, absolute X and Y with a physical unit (cm, exponent), so the
  system knows the real size of the surface.
- Scan Time (0x56, in 100 µs units), Contact Count (0x54), one button (Button 1).
- Feature reports Windows asks for:
  - Device Capabilities: Contact Count Maximum (0x55) and Pad Type (0x59, "no physical
    button").
  - Certification blob (vendor page 0xFF00, usage 0xC5, 256 bytes). Windows reads this
    blob; without it the device may fall back to the plain mouse driver. There is a
    public sample blob used by open projects; **to be confirmed** whether Windows 11
    accepts it over Bluetooth.
  - Input Mode (0x52), Collection Configuration: Windows writes 3 ("touchpad") with
    SET_REPORT; until then the device should behave as a mouse.
  - Function Switch (0x57 surface, 0x58 button), also with SET_REPORT.

The app already answers feature GET_REPORT and SET_REPORT (that is how the wheel
multiplier works today), so this part reuses the existing structure.

## App changes

- A new touch path that **skips** `GestureRecognizer`: each touch frame becomes a report
  with the contacts (id, position, touching or not), at the same fixed rate as
  `ReportPump`.
- Converting dp to logical coordinates with the screen's real physical size (6.7" in
  landscape ≈ 150 × 70 mm), so the system computes the right speed.
- The edge dead zone stays in the app (marking the contact with Confidence = 0, the
  standard way of saying "palm").
- On-screen buttons become the touchpad button (Button 1); the right one becomes the
  system's "two-finger click".
- Vibration: only possible on the on-screen click; the app does not know when the
  system recognized a gesture.
- Speed, acceleration, scrolling and shortcut settings are disabled in this mode (the
  system decides).

Bandwidth: 5 contacts × ~6 bytes + header ≈ 40 bytes per report; at 125 per second that
is 5 KB/s, plenty of headroom for Bluetooth.

## Wi-Fi on Linux (intermediate step, easier)

The computer program can create a multitouch uinput device (`ABS_MT_SLOT`,
`ABS_MT_TRACKING_ID`, `ABS_MT_POSITION_X/Y`, `BTN_TOUCH`, `BTN_TOOL_FINGER` ...
`BTN_TOOL_QUINTTAP`, `INPUT_PROP_POINTER` and `INPUT_PROP_BUTTONPAD`). libinput treats
it as a touchpad. It is the fastest way to validate the "send fingers" path without
depending on Windows or the phone's HID support, and it already gives Hyprland's native
gestures.

## Suggested steps

1. Wi-Fi + multitouch uinput on Linux (new protocol: CONTACTS packet). Validates the
   coordinate conversion and the feel on Hyprland.
2. PTP descriptor over Bluetooth, tested on Linux first (`hid-multitouch`,
   `libinput debug-events`, `hid-decode` from hid-tools).
3. Test on Windows: does it show under Settings > Touchpad? Do three-finger gestures
   work? If the certification blob is rejected, evaluate the behavior without it.
4. Option in the interface and on the Diagnostics screen ("Touchpad mode: on / the
   computer did not enable it").

## Risks

- Windows rejecting the device as a Precision Touchpad (certification blob or some
  feature report not as expected). Only testing will tell.
- Some phones may limit the descriptor size or the `sendReport` rate.
- Switching modes requires registering the HID app again; the computer may need to
  reconnect.
