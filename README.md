# AppControl

Parental control for the home Wi-Fi. One app, two roles: **My phone** (parent) and **Child's device** (Android phone, tablet or TV).

## Set up
1. Install the APK on your phone, choose **My phone** and create a PIN.
2. Install it on each child's Android device, choose **Child's device** and turn on every item in the checklist. If Android says a setting is restricted: Settings > Apps > AppControl > three dots > **Allow restricted settings**.
3. On your phone tap **Add a device** and scan or type the code. Both must be on the same Wi-Fi.
4. In **Home Wi-Fi**, enter your TP-Link router address and password to block any device, including iPhones and other TVs.

### If a TV does not show a setting
Turn on USB/network debugging on the TV and, from a computer with adb, run:

    adb shell settings put secure enabled_accessibility_services com.appcontrol.family/com.appcontrol.family.child.ScreenGuardService
    adb shell cmd notification allow_listener com.appcontrol.family/com.appcontrol.family.child.VideoWatchService
    adb shell appops set com.appcontrol.family GET_USAGE_STATS allow
    adb shell appops set com.appcontrol.family ACTIVATE_VPN allow

The first command replaces other enabled accessibility services. Turn debugging off again afterwards.

## Limits
- YouTube channels can only be blocked on Android devices running the app. A router cannot see channels.
- Changes and monitoring work while the parent phone is on the home Wi-Fi. Saved rules keep working elsewhere.
- Automatic router control is written for TP-Link Archer models with the "stok" web login and has only been tested against a simulated router. Other models open the router's own page.
- A device using a random Wi-Fi (MAC) address can get around a router block. Turn that option off for your home Wi-Fi on the child's device.

## Build
`./gradlew :app:assembleDebug` (JDK 17+, Android SDK 36). For your own release key, add an untracked `keystore.properties`; see `app/build.gradle.kts`.

## Making it hard to remove, and keeping it quiet

All of these are on the child device, under **Parent settings** (PIN-protected):

- **Lock the app on** (setup step): makes AppControl a *device admin*, so Android won't let it be uninstalled. To remove it later, open Parent settings, enter your PIN and tap **Unlock so this app can be removed**. The screen that would turn the admin off is also PIN-gated.
- **Hide the app icon**: takes AppControl out of the app list. To open it again: dial `*#*#227862#*#*` in the phone app, or go to Settings → Apps → AppControl → Open. (On a TV there is no dialer, so leave the icon shown there.)
  - If the icon is still showing after you turn this on, **restart the device**. Some phones (vivo, Xiaomi, Oppo, Realme) cache the app drawer and only drop the icon after a reboot.
- **Remove the VPN key icon**: filters sites through the router instead of this device, so the key at the top goes away. This needs family DNS set on your router (Home Wi-Fi tab). Site blocking then works on your home Wi-Fi only; app and YouTube-channel blocking keep working everywhere.

### What Android does not let any app hide
- **The VPN key icon** cannot be removed while the on-device filter (VPN) is running — the OS forces it. The only way to lose it is the router option above.
- **The foreground-service entry** must exist while protection runs. It is set to the quietest level (no status-bar icon, sits at the bottom of the notification shade); it cannot be removed entirely.
- **An entry in Settings → Accessibility and Settings → Apps** always remains. The app blocks the pages that would turn its protection off, but it cannot erase itself from Settings.

### Truly uninstall-proof lock (Device Owner) — needs a computer, verified working

The in-app "Lock the app on" stops a casual uninstall, but a determined child can still turn it off
from Settings. The only lock Android cannot override is **Device Owner**. With it, the Uninstall
button is greyed out and `adb`/Settings both refuse removal (tested: uninstall fails with
`DELETE_FAILED_DEVICE_POLICY_MANAGER`).

It can only be set on a device that has **no Google/Samsung account added yet**, so on a phone already
in use you must first **factory-reset** it (or use a fresh/rarely-used device). Steps on the child device:

1. Factory reset, and during setup **do not add any account** (skip Google sign-in). Finish to the home screen.
2. Enable Developer options (tap Build number 7 times), then turn on **USB debugging**.
3. Connect it to a computer that has `adb`, then:

        adb install AppControl.apk
        adb shell dpm set-device-owner com.appcontrol.family/.child.AdminReceiver

4. Open AppControl on the device, choose **Child's device**, and finish setup. It can no longer be uninstalled.

To remove it later: open **Parent settings** (your PIN) and tap **Unlock so this app can be removed** — that
releases the lock. Only then can it be uninstalled. (Adding a Google account afterwards is fine.)

### If you can't reset the child's phone
Then no app — this one or any other sideloaded one — can be made fully uninstall-proof on it. Two things
still work and a child cannot undo them from their phone:

- **Router blocking + family DNS** (Home Wi-Fi tab): block that device and filter adult sites at the router.
  This keeps working even if the app is uninstalled, as long as the device is on your home Wi-Fi.
- **Google Family Link** (free, from Google): it is built into Android, ties to the child's Google account,
  and is much harder to remove than any sideloaded app. It is the most robust option for a phone you can't
  reset; you can use it for app limits and screen time, and AppControl + your router for channel and site blocking.

Please use AppControl only on devices you own, for your own children.

## If a child device keeps showing "Offline"

The app now holds a Wi-Fi lock so it stays reachable when the screen is off, and the parent app no longer shows "Offline" for brief blips. But some phones — **vivo, Xiaomi/Redmi, Oppo, Realme, Samsung, Huawei** — aggressively stop background apps, which cuts the connection a few minutes after the screen goes off. On the **child device**, set these (names vary by brand):

- **Battery**: Settings → Apps → AppControl → Battery → **Unrestricted** / **Don't optimize**. (The setup step "Keep running" does part of this.)
- **Auto-start / Autostart**: turn it **on** for AppControl. On vivo: Settings → Apps → **Auto-start** (or i Manager → App manager → Auto-start). Without this the app can't restart itself.
- **Background power / high background usage**: allow it. On vivo: Settings → Battery → **High background power consumption** → allow AppControl.
- **Lock it in Recents**: open Recent apps, find AppControl's card, and lock it (pull the card down, or tap the padlock) so the system won't close it.
- **Keep Wi-Fi on when the screen is off**: Settings → Wi-Fi → (advanced) → **Keep Wi-Fi on during sleep → Always**.

dontkillmyapp.com lists the exact steps per brand. The parent phone only needs to be on the **same home Wi-Fi** to see the device and push changes; changes made while you are away are sent when you are both home again.
