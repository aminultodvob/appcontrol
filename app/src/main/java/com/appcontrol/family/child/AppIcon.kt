package com.appcontrol.family.child

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/** Shows or hides the launcher icon by enabling the launcher alias, leaving the app itself runnable. */
object AppIcon {
    fun setHidden(context: Context, hidden: Boolean) {
        val alias = ComponentName(context.packageName, "com.appcontrol.family.Launcher")
        val state = if (hidden) PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        else PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        runCatching {
            context.packageManager.setComponentEnabledSetting(alias, state, PackageManager.DONT_KILL_APP)
        }
    }
}
