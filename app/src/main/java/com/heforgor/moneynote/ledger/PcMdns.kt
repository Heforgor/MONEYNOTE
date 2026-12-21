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
private val hostWire = byteArrayOf(9) + "moneynote".toByteArray() + byteArrayOf(5) + "local".toByteArray() + byteArrayOf(0)

private data class DnsName(val value: String, val end: Int)

private fun ByteArray.word(offset: Int) = ((this[offset].toInt() and 255) shl 8) or (this[offset+1].toInt() and 255)

private fun nameAt(bytes: ByteArray, offset: Int): DnsName {
    var index = offset
    var end = -1
    val labels = mutableListOf<String>()
    repeat(32) {
        val length = bytes[index++].toInt() and 255
        when {
            length == 0 -> return DnsName(labels.joinToString("."), if (end < 0) index else end)
            length >= 192 -> {
                val next = ((length and 63) shl 8) or (bytes[index++].toInt() and 255)
                require(next < index - 2)
                if (end < 0) end = index
                index = next
            }
            else -> {
                require(length <= 63 && index + length <= bytes.size)
                labels.add(String(bytes, index, length, Charsets.US_ASCII))
                index += length
            }
        }
    }
    error("DNS name too long")
}

internal data class PcDnsMessage(val matchingQuery: Boolean, val unicast: Boolean, val addresses: List<InetAddress>)

internal fun readPcDns(bytes: ByteArray): PcDnsMessage? = runCatching {
    val response = bytes.word(2) and 0x8000 != 0
    val questionCount = bytes.word(4)
    val answerCount = bytes.word(6)
    require(questionCount + answerCount <= 64)
    var offset = 12
    var query = false
    var unicast = false
    repeat(questionCount) {
        val name = nameAt(bytes, offset)
        val type = bytes.word(name.end)
        val klass = bytes.word(name.end + 2)
        if (!response && name.value.equals(PC_HOST, true) && type in setOf(1, 255) && klass and 0x7fff == 1) {
            query = true
            unicast = unicast || klass and 0x8000 != 0
        }
        offset = name.end + 4
    }
    val addresses = mutableListOf<InetAddress>()
    repeat(answerCount) {
        val name = nameAt(bytes, offset)
        val type = bytes.word(name.end)
        val ttl = bytes.word(name.end + 4) or bytes.word(name.end + 6)
        val length = bytes.word(name.end + 8)
        offset = name.end + 10
        require(offset + length <= bytes.size)
        if (response && type == 1 && length == 4 && ttl != 0 && name.value.equals(PC_HOST, true))
            addresses.add(InetAddress.getByAddress(bytes.copyOfRange(offset, offset + 4)))
        offset += length
    }
    PcDnsMessage(query, unicast, addresses)
}.getOrNull()

internal fun pcDnsPacket(address: Inet4Address?, legacyId: Int? = null): ByteArray =
    ByteArrayOutputStream().apply {
        DataOutputStream(this).use { out ->
            out.writeShort(legacyId ?: 0)
            out.writeShort(if (address == null) 0 else 0x8400)
            out.writeShort(if (address == null || legacyId != null) 1 else 0)
            out.writeShort(if (address == null) 0 else 1)
            out.writeInt(0)
            if (address == null || legacyId != null) {
                out.write(hostWire)
                out.writeShort(1)
                out.writeShort(1)
            }
            if (address != null) {
                out.write(hostWire)
                out.writeShort(1)
                out.writeShort(if (legacyId == null) 0x8001 else 1)
                out.writeInt(if (legacyId == null) 30 else 10)
                out.writeShort(4)
                out.write(address.address)
            }
        }
    }.toByteArray()

internal suspend fun advertisePcHost(
    context: Context,
    address: Inet4Address,
    localAddresses: Set<Inet4Address>,
    acceptsPeer: (InetAddress) -> Boolean,
    available: (Boolean) -> Unit
) {
    var lock: WifiManager.MulticastLock? = null
    try {
        val network = NetworkInterface.getByInetAddress(address) ?: return
        lock = context.getSystemService(WifiManager::class.java)?.createMulticastLock("MONEYNOTE:PcMdns")
        lock?.acquire()
        MulticastSocket(null).use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(MDNS_PORT))
            socket.networkInterface = network
            socket.timeToLive = 255
            socket.joinGroup(InetSocketAddress(mdnsGroup, MDNS_PORT), network)
            socket.soTimeout = 250
            fun send(bytes: ByteArray, destination: InetAddress = mdnsGroup, port: Int = MDNS_PORT) {
                socket.send(DatagramPacket(bytes, bytes.size, destination, port))
            }
            send(pcDnsPacket(null))
            val buffer = ByteArray(1500)
            val deadline = System.nanoTime() + 750_000_000
            var ready = false
            var lastReply = 0L
            while (currentCoroutineContext().isActive) {
                if (!ready && System.nanoTime() >= deadline) {
                    send(pcDnsPacket(address))
                    ready = true
                    available(true)
                }
                val packet = DatagramPacket(buffer, buffer.size)
                try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                if (!acceptsPeer(packet.address) || packet.address in localAddresses) continue
                val bytes = buffer.copyOf(packet.length)
                val message = readPcDns(bytes) ?: continue
                if (message.addresses.any { it !in localAddresses }) return
                val now = System.nanoTime()
                if (!ready || !message.matchingQuery || now - lastReply < 250_000_000) continue
                lastReply = now
                val legacy = packet.port != MDNS_PORT
                val result = pcDnsPacket(address, if (legacy) bytes.word(0) else null)
                if (legacy || message.unicast) send(result, packet.address, packet.port) else send(result)
            }
        }
    } catch (_: java.io.IOException) {
        // Multicast is optional on this link. The IP endpoint remains available.
    } catch (_: SecurityException) {
        // A network policy can prevent mDNS while allowing direct IP connections.
    } finally {
        lock?.takeIf { it.isHeld }?.release()
        available(false)
    }
}
