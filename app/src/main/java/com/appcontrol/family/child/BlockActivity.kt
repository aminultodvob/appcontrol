package com.appcontrol.family.child

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.appcontrol.family.ui.AppTheme
import com.appcontrol.family.ui.BlockScreen

/** What a child sees instead of something that is blocked. */
class BlockActivity : ComponentActivity() {
    private var reason by mutableStateOf("")
    private var detail by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        read(intent)
        setContent {
            AppTheme {
                BackHandler { leave() }
                BlockScreen(reason, detail, onLeave = ::leave)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }

    private fun read(i: Intent) {
        reason = i.getStringExtra(REASON).orEmpty()
        detail = i.getStringExtra(DETAIL).orEmpty()
    }

    private fun leave() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        const val REASON = "reason"
        const val DETAIL = "detail"
    }
}
