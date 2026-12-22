package com.heforgor.moneynote.ledger

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.*

internal const val PC_HOST = "moneynote.local"
internal const val PC_PORT = 8080
private const val MDNS_PORT = 5353
private val mdnsGroup = InetAddress.getByName("224.0.0.251")
private val mdnsGroupV6 = InetAddress.getByName("ff02::fb").address
private val hostLabels = PC_HOST.split('.')
private const val DNS_A = 1
private const val DNS_ANY = 255
private const val DNS_IN = 1
private const val TOP_BIT = 0x8000
private const val HOST_TTL = 120

private data class DnsName(val labels: List<String>, val end: Int) {
    fun isPcHost() = labels.size == hostLabels.size &&
        labels.zip(hostLabels).all { (label, host) -> label.equals(host, ignoreCase = true) }
}

private fun ByteArray.word(offset: Int) =
    ((this[offset].toInt() and 255) shl 8) or (this[offset + 1].toInt() and 255)

private fun nameAt(bytes: ByteArray, offset: Int): DnsName {
    var index = offset
    var end = -1
    val labels = mutableListOf<String>()
    repeat(32) {
        val length = bytes[index++].toInt() and 255
        when {
            length == 0 -> return DnsName(labels, if (end < 0) index else end)
            length >= 192 -> {
                val next = ((length and 63) shl 8) or (bytes[index++].toInt() and 255)
                require(next < index - 2)
                if (end < 0) end = index
                index = next
            }
            else -> {
                require(length <= 63 && index + length <= bytes.size)
                labels.add(String(bytes, index, length, Charsets.ISO_8859_1))
                index += length
            }
        }
    }
    error("DNS name too long")
}

internal data class PcDnsQuestion(val labels: List<String>, val type: Int, val klass: Int)

internal data class PcDnsMessage(
    val id: Int,
    val questions: List<PcDnsQuestion>,
    val matchingQuery: Boolean,
    val unicast: Boolean,
    val addresses: List<InetAddress>,
    val proposedAddresses: List<InetAddress>
)

internal fun readPcDns(bytes: ByteArray): PcDnsMessage? = runCatching {
    val flags = bytes.word(2)
    val response = flags and TOP_BIT != 0
    require(flags and 0x780f == 0) // Only standard DNS queries and successful responses.
    val questionCount = bytes.word(4)
    val answerCount = bytes.word(6)
    val authorityCount = bytes.word(8)
    val recordCount = answerCount + authorityCount + bytes.word(10)
    require(questionCount + recordCount <= 64)
    var offset = 12
    var query = false
    var unicast = false
    val questions = List(questionCount) {
        val name = nameAt(bytes, offset)
        val type = bytes.word(name.end)
        val klass = bytes.word(name.end + 2)
        if (!response && name.isPcHost() && (type == DNS_A || type == DNS_ANY) && klass and 0x7fff == DNS_IN) {
            query = true
            unicast = unicast || klass and TOP_BIT != 0
        }
        offset = name.end + 4
        PcDnsQuestion(name.labels, type, klass)
    }
    val addresses = mutableListOf<InetAddress>()
    val proposed = mutableListOf<InetAddress>()
    repeat(recordCount) { record ->
        val name = nameAt(bytes, offset)
        val type = bytes.word(name.end)
        val klass = bytes.word(name.end + 2)
        val hasTtl = (bytes.word(name.end + 4) or bytes.word(name.end + 6)) != 0
        val length = bytes.word(name.end + 8)
        offset = name.end + 10
        require(offset + length <= bytes.size)
        val addressRecord = (type == DNS_A && length == 4) || (type == 28 && length == 16)
        if (addressRecord && hasTtl && klass and 0x7fff == DNS_IN && name.isPcHost()) {
            val address = InetAddress.getByAddress(bytes.copyOfRange(offset, offset + length))
            if (response) addresses.add(address)
            else if (record in answerCount until answerCount + authorityCount) proposed.add(address)
        }
        offset += length
    }
    PcDnsMessage(bytes.word(0), questions, query, unicast, addresses, proposed)
}.getOrNull()

private fun DataOutputStream.writeDnsName(labels: List<String>) {
    labels.forEach { label ->
        val data = label.toByteArray(Charsets.ISO_8859_1)
        writeByte(data.size)
        write(data)
    }
    writeByte(0)
}

private fun DataOutputStream.writePcAddress(address: Inet4Address, klass: Int, ttl: Int) {
    writeDnsName(hostLabels)
    writeShort(DNS_A)
    writeShort(klass)
    writeInt(ttl)
    writeShort(4)
    write(address.address)
}

internal fun pcDnsPacket(
    address: Inet4Address,
    legacyQuery: PcDnsMessage? = null,
    goodbye: Boolean = false
): ByteArray = ByteArrayOutputStream().apply {
    DataOutputStream(this).use { out ->
        val questions = legacyQuery?.questions.orEmpty()
        out.writeShort(legacyQuery?.id ?: 0)
        out.writeShort(0x8400)
        out.writeShort(questions.size)
        out.writeShort(1)
        out.writeInt(0)
        questions.forEach { question ->
            out.writeDnsName(question.labels)
            out.writeShort(question.type)
            out.writeShort(question.klass)
        }
        val ttl = when {
            goodbye -> 0
            legacyQuery != null -> 10
            else -> HOST_TTL
        }
        out.writePcAddress(address, if (legacyQuery == null) TOP_BIT or DNS_IN else DNS_IN, ttl)
    }
}.toByteArray()

internal fun pcDnsProbe(address: Inet4Address): ByteArray = ByteArrayOutputStream().apply {
    DataOutputStream(this).use { out ->
        out.writeShort(0)
        out.writeShort(0)
        out.writeShort(1)
        out.writeShort(0)
        out.writeShort(1)
        out.writeShort(0)
        out.writeDnsName(hostLabels)
        out.writeShort(DNS_ANY)
        out.writeShort(TOP_BIT or DNS_IN)
        out.writePcAddress(address, DNS_IN, HOST_TTL)
    }
}.toByteArray()

internal suspend fun advertisePcHost(
    context: Context,
    network: NetworkInterface,
    address: Inet4Address,
    localAddresses: Set<Inet4Address>,
    acceptsPeer: (InetAddress) -> Boolean,
    available: (Boolean) -> Unit
) {
    var lock: WifiManager.MulticastLock? = null
    try {
        if (!network.supportsMulticast()) return
        // A denied Wi-Fi lock must not prevent advertising on tethered Ethernet.
        lock = runCatching {
            context.getSystemService(WifiManager::class.java)?.createMulticastLock("MONEYNOTE:PcMdns")
                ?.also { it.acquire() }
        }.getOrNull()
        MulticastSocket(null).use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(MDNS_PORT))
            socket.networkInterface = network
            socket.timeToLive = 255
            socket.joinGroup(InetSocketAddress(mdnsGroup, MDNS_PORT), network)
            val linkLocalV6 = network.inetAddresses.toList().filterIsInstance<Inet6Address>()
                .filter { it.isLinkLocalAddress }
            val ipv6Group = if (linkLocalV6.isNotEmpty()) {
                runCatching {
                    Inet6Address.getByAddress(null, mdnsGroupV6, network.index).also {
                        socket.joinGroup(InetSocketAddress(it, MDNS_PORT), network)
                    }
                }.getOrNull()
            } else null
            socket.soTimeout = 100

            fun send(bytes: ByteArray, destination: InetAddress, port: Int = MDNS_PORT) {
                socket.send(DatagramPacket(bytes, bytes.size, destination, port))
            }
            fun announce(bytes: ByteArray) {
                send(bytes, mdnsGroup)
                if (ipv6Group != null) runCatching { send(bytes, ipv6Group) }
            }

            val buffer = ByteArray(1500)
            val probe = pcDnsProbe(address)
            var nextProbe = System.nanoTime() + kotlin.random.Random.nextLong(250_000_000L)
            var probes = 0
            var ready = false
            var secondAnnouncement = Long.MAX_VALUE
            var lastUnicast = Long.MIN_VALUE
            var lastMulticastV4 = Long.MIN_VALUE
            var lastMulticastV6 = Long.MIN_VALUE
            try {
                while (currentCoroutineContext().isActive) {
                    val now = System.nanoTime()
                    if (!ready && now >= nextProbe) {
                        if (probes < 3) {
                            announce(probe)
                            probes++
                            nextProbe = now + 250_000_000L
                        } else {
                            // Enable the HTTP host before clients can learn the address.
                            ready = true
                            available(true)
                            announce(pcDnsPacket(address))
                            secondAnnouncement = now + 1_000_000_000L
                        }
                    }
                    if (now >= secondAnnouncement) {
                        announce(pcDnsPacket(address))
                        secondAnnouncement = Long.MAX_VALUE
                    }

                    val packet = DatagramPacket(buffer, buffer.size)
                    try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                    val peer = packet.address
                    val fromV6 = peer is Inet6Address && ipv6Group != null
                    if (fromV6) {
                        if (!peer.isLinkLocalAddress || peer.scopeId != network.index || peer in linkLocalV6) continue
                    } else if (!acceptsPeer(peer) || peer in localAddresses) continue
                    val message = readPcDns(buffer.copyOf(packet.length)) ?: continue
                    if (message.addresses.any { it !in localAddresses }) return
                    // Fall back to IP if another host is simultaneously claiming this name.
                    if (!ready && message.proposedAddresses.any { it !in localAddresses }) return
                    if (!ready || !message.matchingQuery) continue

                    val legacy = packet.port != MDNS_PORT
                    val answer = pcDnsPacket(address, legacyQuery = message.takeIf { legacy })
                    val replyAt = System.nanoTime()
                    if ((legacy || message.unicast) && answer.size <= buffer.size &&
                        (lastUnicast == Long.MIN_VALUE || replyAt - lastUnicast >= 250_000_000L)
                    ) {
                        lastUnicast = replyAt
                        // An unreachable peer should not stop advertising on the link.
                        runCatching { send(answer, peer, packet.port) }
                    }
                    if (!legacy) {
                        val destination = if (fromV6) checkNotNull(ipv6Group) else mdnsGroup
                        val last = if (fromV6) lastMulticastV6 else lastMulticastV4
                        // Multicast also reaches clients whose UDP port is shared by multiple responders.
                        if (last == Long.MIN_VALUE || replyAt - last >= 1_000_000_000L) {
                            runCatching { send(answer, destination) }
                            if (fromV6) lastMulticastV6 = replyAt else lastMulticastV4 = replyAt
                        }
                    }
                }
            } finally {
                if (ready) {
                    val goodbye = pcDnsPacket(address, goodbye = true)
                    runCatching { send(goodbye, mdnsGroup) }
                    if (ipv6Group != null) runCatching { send(goodbye, ipv6Group) }
                }
            }
        }
    } catch (_: java.io.IOException) {
        // Multicast is optional on this link. The IP endpoint remains available.
    } catch (_: SecurityException) {
        // A network policy can prevent mDNS while allowing direct IP connections.
    } finally {
        available(false)
        lock?.takeIf { it.isHeld }?.release()
    }
}
