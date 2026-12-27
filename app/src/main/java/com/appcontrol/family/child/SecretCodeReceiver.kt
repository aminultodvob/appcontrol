package com.appcontrol.family.child

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.appcontrol.family.MainActivity

/** Lets a parent reopen the app after the icon is hidden, by dialling *#*#227862#*#* (A-P-C-T-R-L). */
class SecretCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching {
            context.startActivity(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
