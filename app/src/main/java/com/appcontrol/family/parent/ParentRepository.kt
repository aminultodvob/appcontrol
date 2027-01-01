package com.appcontrol.family.parent

import android.content.Context
import android.net.Uri
import com.appcontrol.family.child.DeviceInfo
import com.appcontrol.family.core.ActivityEvent
import com.appcontrol.family.core.ActivityLog
import com.appcontrol.family.core.AppJson
import com.appcontrol.family.core.ChildStatus
import com.appcontrol.family.core.InstalledApp
import com.appcontrol.family.core.RpcOp
import com.appcontrol.family.core.RpcRequest
import com.appcontrol.family.core.RpcResponse
import com.appcontrol.family.core.Rules
import com.appcontrol.family.core.SecretBox
import com.appcontrol.family.core.SecureChannel
import com.appcontrol.family.router.RouterDns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class Child(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    /** Pairing key, encrypted with this phone's keystore. */
    val sealedKey: String,
    val rules: Rules = Rules(),
    /** True while the latest rules have not reached the device yet. */
    val rulesPending: Boolean = false,
    val status: ChildStatus? = null,
    val lastSeen: Long = 0,
    val reachable: Boolean = false,
)

@Serializable
data class RouterLogin(
    val address: String,
    val username: String,
    val sealedPassword: String,
    val model: String = "",
    /** DNS servers from before the whole-home filter was switched on. */
    val dnsBeforeFilter: Pair<String, String>? = null,
)

@Serializable
data class ParentState(
    val children: List<Child> = emptyList(),
    val router: RouterLogin? = null,
    /** Names the parent gave to devices, by MAC address. */
    val deviceNames: Map<String, String> = emptyMap(),
    val alerts: Boolean = true,
)

data class PairingInfo(val host: String, val port: Int, val code: String) {
    companion object {
        /** Reads the QR code shown by a child device. */
        fun fromQr(text: String): PairingInfo? {
            val uri = runCatching { Uri.parse(text) }.getOrNull() ?: return null
            if (uri.scheme != "appcontrol" || uri.host != "pair") return null
            val host = uri.getQueryParameter("h")?.takeIf { it.isNotBlank() } ?: return null
            val port = uri.getQueryParameter("p")?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val code = SecureChannel.cleanCode(uri.getQueryParameter("c").orEmpty())
            return if (code.length == SecureChannel.CODE_LENGTH) PairingInfo(host, port, code) else null
        }
    }
}

/** Everything the parent phone knows, saved to disk, plus the operations on paired child devices. */
class ParentRepository private constructor(private val context: Context) {
    private val prefs = context.getSharedPreferences("parent", Context.MODE_PRIVATE)
    private val log = ActivityLog.get(context)
    private val finder = ChildFinder(context)
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val channels = ConcurrentHashMap<String, SecureChannel>()
    private val mutable = MutableStateFlow(load())

    val state: StateFlow<ParentState> = mutable

    fun child(id: String): Child? = state.value.children.firstOrNull { it.id == id }

    private fun change(block: (ParentState) -> ParentState) {
        mutable.update(block)
        synchronized(prefs) {
            prefs.edit().putString("state", AppJson.encodeToString(ParentState.serializer(), mutable.value)).apply()
        }
    }

    private fun changeChild(id: String, block: (Child) -> Child) =
        change { s -> s.copy(children = s.children.map { if (it.id == id) block(it) else it }) }

    private fun load(): ParentState = prefs.getString("state", null)
        ?.let { runCatching { AppJson.decodeFromString(ParentState.serializer(), it) }.getOrNull() } ?: ParentState()

    // --- Child devices ---

    suspend fun pair(info: PairingInfo): Child = withContext(Dispatchers.IO) {
        val hello = ChildClient.hello(info.host, info.port)
        val key = SecureChannel.deriveKey(info.code, hello.deviceId)
        val request = RpcRequest(RpcOp.PAIR, parentName = DeviceInfo.modelName)
        val response = ChildClient.call(info.host, info.port, hello.deviceId, SecureChannel(key), request)
        val child = Child(
            hello.deviceId, hello.name, info.host, info.port, SecretBox.seal(key),
            rules = response.rules ?: Rules(), status = response.status,
            lastSeen = System.currentTimeMillis(), reachable = true,
        )
        channels.remove(child.id)
        change { s -> s.copy(children = s.children.filter { it.id != child.id } + child) }
        child
    }

    suspend fun discover(): List<FoundChild> = finder.find(4_000)

    /** Saves new rules at once and sends them; if the device is away they go out at the next sync. */
    suspend fun setRules(id: String, block: (Rules) -> Rules) {
        changeChild(id) { it.copy(rules = block(it.rules), rulesPending = true) }
        runCatching { sync(id) }
    }

    /** Pushes waiting rules, then fetches status and new activity. Returns the new events. */
    suspend fun sync(id: String): List<ActivityEvent> = withContext(Dispatchers.IO) {
        locks.getOrPut(id) { Mutex() }.withLock {
            try {
                val before = child(id) ?: return@withLock emptyList()
                val request = if (before.rulesPending) RpcRequest(RpcOp.SET_RULES, rules = before.rules) else RpcRequest(RpcOp.STATUS)
                val response = call(id, request)
                changeChild(id) {
                    // Rules may have been edited again while this request was on its way.
                    val stillPending = it.rulesPending && it.rules != before.rules || (!before.rulesPending && it.rulesPending)
                    it.copy(
                        status = response.status, name = response.status?.name ?: it.name,
                        lastSeen = System.currentTimeMillis(), reachable = true, rulesPending = stillPending,
                        // Another parent phone may have changed the rules.
                        rules = if (stillPending) it.rules else response.rules ?: it.rules,
                    )
                }
                val fresh = ArrayList<ActivityEvent>()
                val latest = response.status?.latestRev ?: 0
                if (latest < log.latestRev(id)) log.clear(id) // the child app was reinstalled
                while (log.latestRev(id) < latest) {
                    val batch = call(id, RpcRequest(RpcOp.EVENTS, sinceRev = log.latestRev(id))).events
                    if (batch.isEmpty()) break
                    log.store(id, batch)
                    fresh += batch
                }
                fresh
            } catch (e: Exception) {
                // A single missed poll is common on Wi-Fi (the device dozes for a moment); only show it as
                // offline once it has been unreachable for a while, so the status does not flicker.
                changeChild(id) {
                    it.copy(reachable = it.lastSeen > 0 && System.currentTimeMillis() - it.lastSeen < OFFLINE_GRACE_MS)
                }
                throw e
            }
        }
    }

    suspend fun apps(id: String): List<InstalledApp> =
        withContext(Dispatchers.IO) { call(id, RpcRequest(RpcOp.APPS)).apps }

    suspend fun recentEvents(id: String): List<ActivityEvent> =
        withContext(Dispatchers.IO) { log.recent(id, 1_000) }

    fun forget(id: String) {
        change { s -> s.copy(children = s.children.filter { it.id != id }) }
        channels.remove(id)
        log.clear(id)
    }

    /** Calls the device at its last address and, if it has moved, looks for it on the network. */
    private suspend fun call(id: String, request: RpcRequest): RpcResponse {
        val c = child(id) ?: throw IOException("This device was removed.")
        val channel = channels.getOrPut(id) {
            SecureChannel(SecretBox.open(c.sealedKey) ?: throw IOException("Pair this device again."))
        }
        return try {
            ChildClient.call(c.host, c.port, id, channel, request)
        } catch (e: WrongCodeException) {
            throw e
        } catch (e: IOException) {
            val moved = finder.find(4_000, stopAt = id).firstOrNull { it.deviceId == id } ?: throw e
            if (moved.host == c.host && moved.port == c.port) throw e
            changeChild(id) { it.copy(host = moved.host, port = moved.port) }
            ChildClient.call(moved.host, moved.port, id, channel, request)
        }
    }

    // --- Router ---

    fun saveRouter(address: String, username: String, password: String, model: String) =
        change { it.copy(router = RouterLogin(address, username, SecretBox.seal(password.toByteArray()), model, it.router?.dnsBeforeFilter)) }

    fun routerPassword(): String? = state.value.router?.let { SecretBox.open(it.sealedPassword) }?.let { String(it) }

    fun rememberDns(dns: RouterDns?) = change { s ->
        s.copy(router = s.router?.copy(dnsBeforeFilter = dns?.let { it.primary to it.secondary }))
    }

    fun forgetRouter() = change { it.copy(router = null) }

    fun nameDevice(mac: String, name: String) = change {
        it.copy(deviceNames = if (name.isBlank()) it.deviceNames - mac else it.deviceNames + (mac to name.trim()))
    }

    fun setAlerts(on: Boolean) = change { it.copy(alerts = on) }

    companion object {
        private const val OFFLINE_GRACE_MS = 120_000L
        @Volatile private var instance: ParentRepository? = null
        fun get(context: Context): ParentRepository = instance ?: synchronized(this) {
            instance ?: ParentRepository(context.applicationContext).also { instance = it }
        }
    }
}
