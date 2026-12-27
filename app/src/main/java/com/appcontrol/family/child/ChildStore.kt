package com.appcontrol.family.child

import android.content.Context
import com.appcontrol.family.core.AppJson
import com.appcontrol.family.core.Rules
import com.appcontrol.family.core.SecretBox
import com.appcontrol.family.core.SecureChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What a child device remembers: who it is, its pairing code and the rules it must follow. */
class ChildStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("child", Context.MODE_PRIVATE)
    private val rulesState = MutableStateFlow(loadRules())
    private val pairedState = MutableStateFlow(prefs.getString("pairedWith", "").orEmpty())

    val rules: StateFlow<Rules> = rulesState
    val pairedWith: StateFlow<String> = pairedState

    val deviceId: String = prefs.getString("deviceId", null)
        ?: SecureChannel.randomHex(8).also { prefs.edit().putString("deviceId", it).apply() }

    var name: String
        get() = prefs.getString("name", null) ?: DeviceInfo.modelName
        set(v) { prefs.edit().putString("name", v).apply() }

    /** Set once the parent finishes setup; settings protection starts only then. */
    var setupDone: Boolean
        get() = prefs.getBoolean("setupDone", false)
        set(v) { prefs.edit().putBoolean("setupDone", v).apply() }

    /** False routes site filtering through the router instead of a local VPN, so no VPN key shows. */
    var filterOnDevice: Boolean
        get() = prefs.getBoolean("filterOnDevice", true)
        set(v) { prefs.edit().putBoolean("filterOnDevice", v).apply() }

    /** Hides the launcher icon on this device. */
    var hideIcon: Boolean
        get() = prefs.getBoolean("hideIcon", false)
        set(v) { prefs.edit().putBoolean("hideIcon", v).apply() }

    /** Turned on once the device admin is active, so the parent is alerted if it is later switched off. */
    var uninstallLock: Boolean
        get() = prefs.getBoolean("uninstallLock", false)
        set(v) { prefs.edit().putBoolean("uninstallLock", v).apply() }

    val pairingCode: String
        @Synchronized get() = prefs.getString("code", null)?.let { SecretBox.open(it) }?.let { String(it) } ?: newPairingCode()

    @Volatile private var cachedChannel: SecureChannel? = null

    val channel: SecureChannel
        @Synchronized get() = cachedChannel
            ?: SecureChannel(SecureChannel.deriveKey(pairingCode, deviceId)).also { cachedChannel = it }

    /** Makes a new code. Parent phones that used the old one must pair again. */
    @Synchronized fun newPairingCode(): String {
        val code = SecureChannel.newCode()
        prefs.edit().putString("code", SecretBox.seal(code.toByteArray())).remove("pairedWith").apply()
        cachedChannel = null
        pairedState.value = ""
        return code
    }

    fun setRules(r: Rules) {
        prefs.edit().putString("rules", AppJson.encodeToString(Rules.serializer(), r)).apply()
        rulesState.value = r
    }

    fun setPaired(parentName: String) {
        val name = parentName.ifBlank { "Parent phone" }
        prefs.edit().putString("pairedWith", name).apply()
        pairedState.value = name
    }

    private fun loadRules(): Rules = prefs.getString("rules", null)
        ?.let { runCatching { AppJson.decodeFromString(Rules.serializer(), it) }.getOrNull() } ?: Rules()

    companion object {
        @Volatile private var instance: ChildStore? = null
        fun get(context: Context): ChildStore =
            instance ?: synchronized(this) { instance ?: ChildStore(context).also { instance = it } }
    }
}
