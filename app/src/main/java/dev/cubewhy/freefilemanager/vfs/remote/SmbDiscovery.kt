package dev.cubewhy.freefilemanager.vfs.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.coroutines.resume

data class DiscoveredSmbHost(
    val host: String,
    val port: Int = 445,
    val name: String? = null
)

object SmbDiscovery {
    private const val MDNS_SMB_SERVICE_TYPE = "_smb._tcp."
    private const val WS_DISCOVERY_ADDR = "239.255.255.250"
    private const val WS_DISCOVERY_PORT = 3702
    private const val NBNS_PORT = 137
    private const val SMB_DEFAULT_PORT = 445
    private const val SUBNET_SCAN_CONCURRENCY = 48
    private const val TCP_PROBE_TIMEOUT_MS = 350

    fun discover(context: Context): Flow<List<DiscoveredSmbHost>> = callbackFlow {
        val appContext = context.applicationContext
        val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = runCatching {
            wifiManager?.createMulticastLock("ffm_smb_discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()

        val hosts = linkedMapOf<String, DiscoveredSmbHost>()
        val hostsMutex = Mutex()

        suspend fun reportHost(host: String, port: Int = SMB_DEFAULT_PORT, name: String? = null) {
            val cleanHost = host.trim().removePrefix("/")
            if (cleanHost.isEmpty()) return
            val cleanName = name?.trim()?.takeIf { it.isNotEmpty() && !it.equals(cleanHost, ignoreCase = true) }
            val key = "$cleanHost:$port"
            val snapshot = hostsMutex.withLock {
                val existing = hosts[key]
                val merged = if (existing == null) {
                    DiscoveredSmbHost(host = cleanHost, port = port, name = cleanName)
                } else {
                    existing.copy(name = existing.name ?: cleanName)
                }
                if (existing == merged) return
                hosts[key] = merged
                hosts.values.sortedWith(
                    compareBy<DiscoveredSmbHost>({ it.name == null }, { (it.name ?: it.host).lowercase() }, { it.host })
                )
            }
            trySend(snapshot)
        }

        // 1. mDNS / DNS-SD (_smb._tcp.)
        val nsdCleanup = startNsdDiscovery(
            context = appContext,
            scope = this,
            onHostFound = { host, port, name -> reportHost(host, port, name) }
        )

        // 2. WS-Discovery (Windows 10/11, wsdd, NAS)
        val wsJob = launch(Dispatchers.IO) {
            runWsDiscovery(
                onCandidate = { ip ->
                    launch(Dispatchers.IO) {
                        if (isTcpPortOpen(ip, SMB_DEFAULT_PORT, 600)) {
                            reportHost(ip, SMB_DEFAULT_PORT)
                            val resolved = resolveHostName(ip)
                            if (resolved != null) {
                                reportHost(ip, SMB_DEFAULT_PORT, resolved)
                            }
                        }
                    }
                }
            )
        }

        // 3. Local /24 subnet TCP 445 scan + NetBIOS / rDNS name lookup
        val subnetJob = launch(Dispatchers.IO) {
            scanLocalSubnet(
                onHostOpen = { ip ->
                    launch(Dispatchers.IO) {
                        reportHost(ip, SMB_DEFAULT_PORT)
                        val resolved = resolveHostName(ip)
                        if (resolved != null) {
                            reportHost(ip, SMB_DEFAULT_PORT, resolved)
                        }
                    }
                }
            )
        }

        awaitClose {
            wsJob.cancel()
            subnetJob.cancel()
            try { nsdCleanup() } catch (_: Throwable) {}
            try {
                if (multicastLock?.isHeld == true) {
                    multicastLock.release()
                }
            } catch (_: Throwable) {}
        }
    }.flowOn(Dispatchers.IO)

    private fun startNsdDiscovery(
        context: Context,
        scope: CoroutineScope,
        onHostFound: suspend (host: String, port: Int, name: String?) -> Unit
    ): () -> Unit {
        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
            ?: return {}

        val executor = Executors.newSingleThreadExecutor()
        val activeCallbacks = mutableListOf<Any>()
        val resolveQueue = Channel<NsdServiceInfo>(Channel.UNLIMITED)

        val legacyResolveJob = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            scope.launch(Dispatchers.IO) {
                for (info in resolveQueue) {
                    val resolved = resolveServiceLegacy(nsdManager, info) ?: continue
                    val address = pickBestAddress(resolved) ?: continue
                    val port = resolved.port.takeIf { it in 1..65535 } ?: SMB_DEFAULT_PORT
                    onHostFound(address, port, resolved.serviceName)
                }
            }
        } else {
            null
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceLost(service: NsdServiceInfo) = Unit

            override fun onServiceFound(service: NsdServiceInfo) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val cb = object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
                        override fun onServiceLost() = Unit
                        override fun onServiceInfoCallbackUnregistered() = Unit
                        override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                            val address = pickBestAddress(serviceInfo) ?: return
                            val port = serviceInfo.port.takeIf { it in 1..65535 } ?: SMB_DEFAULT_PORT
                            scope.launch { onHostFound(address, port, serviceInfo.serviceName) }
                        }
                    }
                    synchronized(activeCallbacks) {
                        activeCallbacks += cb
                    }
                    try {
                        nsdManager.registerServiceInfoCallback(service, executor, cb)
                    } catch (_: Throwable) {}
                } else {
                    resolveQueue.trySend(service)
                }
            }
        }

        val started = runCatching {
            nsdManager.discoverServices(MDNS_SMB_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            true
        }.getOrDefault(false)

        return {
            legacyResolveJob?.cancel()
            resolveQueue.close()
            if (started) {
                try { nsdManager.stopServiceDiscovery(discoveryListener) } catch (_: Throwable) {}
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                synchronized(activeCallbacks) {
                    activeCallbacks.forEach { cb ->
                        try {
                            nsdManager.unregisterServiceInfoCallback(cb as NsdManager.ServiceInfoCallback)
                        } catch (_: Throwable) {}
                    }
                    activeCallbacks.clear()
                }
            }
            executor.shutdownNow()
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolveServiceLegacy(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo
    ): NsdServiceInfo? = withTimeoutOrNull(3_000L) {
        suspendCancellableCoroutine { cont ->
            val listener = object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    if (cont.isActive) cont.resume(null)
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    if (cont.isActive) cont.resume(info)
                }
            }
            try {
                nsdManager.resolveService(serviceInfo, listener)
            } catch (_: Throwable) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun pickBestAddress(info: NsdServiceInfo): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val addrs = info.hostAddresses
            val ipv4 = addrs.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            val chosen = ipv4 ?: addrs.firstOrNull { !it.isLoopbackAddress }
            return chosen?.hostAddress?.substringBefore('%')
        }
        return info.host?.hostAddress?.substringBefore('%')
    }

    private suspend fun runWsDiscovery(onCandidate: (String) -> Unit) {
        val probeXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <soap:Envelope
                xmlns:soap="http://www.w3.org/2003/05/soap-envelope"
                xmlns:wsa="http://schemas.xmlsoap.org/ws/2004/08/addressing"
                xmlns:wsd="http://schemas.xmlsoap.org/ws/2005/04/discovery"
                xmlns:wsdp="http://schemas.xmlsoap.org/ws/2006/02/devprof">
              <soap:Header>
                <wsa:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</wsa:To>
                <wsa:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</wsa:Action>
                <wsa:MessageID>urn:uuid:${UUID.randomUUID()}</wsa:MessageID>
              </soap:Header>
              <soap:Body>
                <wsd:Probe>
                  <wsd:Types>wsdp:Device</wsd:Types>
                </wsd:Probe>
              </soap:Body>
            </soap:Envelope>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        try {
            DatagramSocket().use { socket ->
                socket.soTimeout = 400
                val group = InetAddress.getByName(WS_DISCOVERY_ADDR)
                val packet = DatagramPacket(probeXml, probeXml.size, group, WS_DISCOVERY_PORT)
                socket.send(packet)

                val seen = hashSetOf<String>()
                val recvBuf = ByteArray(8192)
                val deadline = System.currentTimeMillis() + 2_500L
                while (System.currentTimeMillis() < deadline) {
                    val recvPacket = DatagramPacket(recvBuf, recvBuf.size)
                    try {
                        socket.receive(recvPacket)
                        val ip = recvPacket.address?.hostAddress ?: continue
                        if (seen.add(ip)) {
                            onCandidate(ip)
                        }
                    } catch (_: SocketTimeoutException) {
                        // Continue until deadline
                    }
                }
            }
        } catch (_: Throwable) {}
    }

    private suspend fun scanLocalSubnet(onHostOpen: (String) -> Unit) = coroutineScope {
        val localIpv4 = findLocalPrivateIpv4() ?: return@coroutineScope
        val parts = localIpv4.split('.')
        if (parts.size != 4) return@coroutineScope
        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
        val selfOctet = parts[3].toIntOrNull()

        val semaphore = Semaphore(SUBNET_SCAN_CONCURRENCY)
        for (octet in 1..254) {
            if (!isActive) break
            if (octet == selfOctet) continue
            val candidateIp = "$prefix.$octet"
            launch(Dispatchers.IO) {
                semaphore.withPermit {
                    if (isTcpPortOpen(candidateIp, SMB_DEFAULT_PORT, TCP_PROBE_TIMEOUT_MS)) {
                        onHostOpen(candidateIp)
                    }
                }
            }
        }
        // Keep coroutine alive slightly so discovery doesn't finish instantaneously before mDNS
        delay(200)
    }

    private fun findLocalPrivateIpv4(): String? {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }
            .getOrNull()
            .orEmpty()

        val candidates = mutableListOf<Pair<Int, String>>()
        for (iface in interfaces) {
            if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
            val ifaceName = iface.name.lowercase()
            val priority = when {
                ifaceName.startsWith("wlan") || ifaceName.startsWith("wifi") -> 0
                ifaceName.startsWith("eth") || ifaceName.startsWith("en") -> 1
                else -> 2
            }
            for (addr in iface.inetAddresses.toList()) {
                if (addr is Inet4Address && !addr.isLoopbackAddress && isPrivateIpv4(addr.address)) {
                    val ip = addr.hostAddress ?: continue
                    candidates += priority to ip
                }
            }
        }
        return candidates.minByOrNull { it.first }?.second
    }

    private fun isPrivateIpv4(bytes: ByteArray): Boolean {
        if (bytes.size != 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        return b0 == 10 ||
                (b0 == 172 && b1 in 16..31) ||
                (b0 == 192 && b1 == 168)
    }

    private fun isTcpPortOpen(host: String, port: Int, timeoutMs: Int): Boolean =
        runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        }.getOrDefault(false)

    private fun resolveHostName(ip: String): String? {
        queryNetBiosName(ip)?.let { return it }
        return runCatching {
            val addr = InetAddress.getByName(ip)
            val canonical = addr.canonicalHostName.trim().removeSuffix(".")
            canonical.takeIf { it.isNotEmpty() && it != ip }
        }.getOrNull()
    }

    /**
     * Sends a NetBIOS Node Status Request (NBSTAT, UDP 137) to resolve Windows/Samba hostnames.
     */
    private fun queryNetBiosName(ip: String): String? = runCatching {
        val query = byteArrayOf(
            0xA2.toByte(), 0x48, // Transaction ID
            0x00, 0x00,          // Flags
            0x00, 0x01,          // Questions = 1
            0x00, 0x00,          // Answer RRs
            0x00, 0x00,          // Authority RRs
            0x00, 0x00,          // Additional RRs
            0x20,                // Length = 32
            // Encoded "*" followed by 15 NUL bytes
            0x43, 0x4B,
            0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41,
            0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41,
            0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41,
            0x00,                // Terminator
            0x00, 0x21,          // Type: NBSTAT
            0x00, 0x01           // Class: IN
        )

        DatagramSocket().use { socket ->
            socket.soTimeout = 500
            val target = InetAddress.getByName(ip)
            socket.send(DatagramPacket(query, query.size, target, NBNS_PORT))

            val buf = ByteArray(1024)
            val resp = DatagramPacket(buf, buf.size)
            socket.receive(resp)
            val len = resp.length
            // Header (12) + Name (34) + Type/Class/TTL/RdLen (10) = 56; byte 56 is NUM_NAMES
            if (len < 57) return@runCatching null
            val numNames = buf[56].toInt() and 0xFF
            var offset = 57
            var fallbackName: String? = null
            repeat(numNames) {
                if (offset + 18 > len) return@repeat
                val rawName = String(buf, offset, 15, Charsets.US_ASCII).trim()
                val suffix = buf[offset + 15].toInt() and 0xFF
                val flags = ((buf[offset + 16].toInt() and 0xFF) shl 8) or (buf[offset + 17].toInt() and 0xFF)
                val isGroup = (flags and 0x8000) != 0
                offset += 18

                if (rawName.isNotEmpty() && !isGroup) {
                    if (suffix == 0x20 || suffix == 0x00) {
                        return@runCatching rawName
                    }
                    if (fallbackName == null) {
                        fallbackName = rawName
                    }
                }
            }
            fallbackName
        }
    }.getOrNull()
}