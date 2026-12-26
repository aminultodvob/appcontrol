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
