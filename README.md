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

### Strongest lock (optional, needs a computer)
Making AppControl the **device owner** gives a much harder uninstall lock. It only works on a device with no accounts added yet (or just factory-reset), set from a computer with adb:

    adb shell dpm set-device-owner com.appcontrol.family/.child.AdminReceiver

To undo it later you factory-reset the device, so use this only on a dedicated kid's tablet or TV.

Please use AppControl only on devices you own, for your own children.

## If a child device keeps showing "Offline"

The app now holds a Wi-Fi lock so it stays reachable when the screen is off, and the parent app no longer shows "Offline" for brief blips. But some phones — **vivo, Xiaomi/Redmi, Oppo, Realme, Samsung, Huawei** — aggressively stop background apps, which cuts the connection a few minutes after the screen goes off. On the **child device**, set these (names vary by brand):

- **Battery**: Settings → Apps → AppControl → Battery → **Unrestricted** / **Don't optimize**. (The setup step "Keep running" does part of this.)
- **Auto-start / Autostart**: turn it **on** for AppControl. On vivo: Settings → Apps → **Auto-start** (or i Manager → App manager → Auto-start). Without this the app can't restart itself.
- **Background power / high background usage**: allow it. On vivo: Settings → Battery → **High background power consumption** → allow AppControl.
- **Lock it in Recents**: open Recent apps, find AppControl's card, and lock it (pull the card down, or tap the padlock) so the system won't close it.
- **Keep Wi-Fi on when the screen is off**: Settings → Wi-Fi → (advanced) → **Keep Wi-Fi on during sleep → Always**.

dontkillmyapp.com lists the exact steps per brand. The parent phone only needs to be on the **same home Wi-Fi** to see the device and push changes; changes made while you are away are sent when you are both home again.
