package com.appcontrol.family.parent

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.appcontrol.family.child.GuardService
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

data class FoundChild(val deviceId: String, val host: String, val port: Int)

/** Finds child devices that announce themselves on the home network. */
class ChildFinder(context: Context) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val oneAtATime = Mutex()

    suspend fun find(timeoutMs: Long, stopAt: String? = null): List<FoundChild> = oneAtATime.withLock {
        val services = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String?) = Unit
            override fun onDiscoveryStopped(type: String?) = Unit
            override fun onStartDiscoveryFailed(type: String?, code: Int) { services.close() }
            override fun onStopDiscoveryFailed(type: String?, code: Int) = Unit
            override fun onServiceLost(info: NsdServiceInfo?) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                if (info.serviceName.startsWith(PREFIX)) services.trySend(info)
            }
        }
        val found = LinkedHashMap<String, FoundChild>()
        runCatching { nsd.discoverServices(GuardService.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { return@withLock emptyList() }
        withTimeoutOrNull(timeoutMs) {
            for (service in services) {
                val child = resolve(service) ?: continue
                found[child.deviceId] = child
                if (child.deviceId == stopAt) break
            }
        }
        runCatching { nsd.stopServiceDiscovery(listener) }
        found.values.toList()
    }

    // Android resolves one service at a time, which the loop above respects.
    @Suppress("DEPRECATION")
    private suspend fun resolve(info: NsdServiceInfo): FoundChild? = suspendCancellableCoroutine { done ->
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(i: NsdServiceInfo?, code: Int) { if (done.isActive) done.resume(null) }
            override fun onServiceResolved(i: NsdServiceInfo) {
                // A renamed duplicate looks like "AppControl-abcd (2)".
                val id = i.serviceName.removePrefix(PREFIX).substringBefore(' ')
                val address = i.host
                val host = address?.hostAddress?.let { if (':' in it) "[${it.substringBefore('%')}]" else it }
                if (done.isActive) done.resume(host?.let { FoundChild(id, it, i.port) })
            }
        })
    }

    private companion object { const val PREFIX = "AppControl-" }
}
