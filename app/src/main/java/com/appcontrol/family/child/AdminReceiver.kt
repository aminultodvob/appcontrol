package com.appcontrol.family.child

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

/**
 * Being an active device admin is what stops a child uninstalling the app. It holds no extra powers;
 * the empty policy list means it can only block its own removal. The parent lifts it from the
 * PIN-protected setup screen ("Unlock so this app can be removed").
 */
class AdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        // If this was set up as Device Owner, lock uninstall at the OS level right away.
        DeviceInfo(context).enforceStrongLock()
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "Turning this off would let this device's apps be removed. Ask your parent."
}
