package com.heforgor.moneynote.ledger

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.*
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.Semaphore

internal const val PC_LOCAL_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
internal fun pcNetworkGranted(context: Context): Boolean =
    Build.VERSION.SDK_INT < 37 || context.checkSelfPermission(PC_LOCAL_PERMISSION) == PackageManager.PERMISSION_GRANTED

internal data class PcConnection(
    val addresses: List<String> = emptyList(),
    val pin: String? = null,
    val connected: Boolean = false,
    val error: String? = null,
    val active: Boolean = false,
    val namedAddress: String? = null
)

internal class PcPairing(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val random = SecureRandom()
    val pin = random.nextInt(10_000).toString().padStart(4, '0')
    private val deadline = now() + 300_000
    private var remaining = 5
    private var nextAttempt = Long.MIN_VALUE
    private var session: String? = null
    private var expires = 0L
    private var peer: String? = null

    @Synchronized fun pair(code: String, address: String): String? {
        if (!canPair() || now() < nextAttempt) return null
        remaining--
        nextAttempt = now() + 2_000
        if (code != pin) return null
        expires = now() + 3_600_000
        peer = address
        return Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
            .also { session = it }
    }
    @Synchronized fun throttled() = canPair() && now() < nextAttempt
    @Synchronized fun canPair() = session == null && remaining > 0 && now() < deadline
    @Synchronized fun connected() = session != null && now() < expires
    @Synchronized fun trusted(token: String?, address: String) = token != null && connected() && token == session && address == peer
    @Synchronized fun status(): Pair<Boolean, String?> = connected() to pin.takeIf { canPair() }
}

private data class PcNetwork(val network: NetworkInterface, val address: Inet4Address, val prefix: Int) {
    fun includes(peer: InetAddress): Boolean {
        if (peer !is Inet4Address || !peer.isPrivateLan()) return false
        val ours = address.address
        val theirs = peer.address
        return ours.indices.all { i ->
            val bits = (prefix - i * 8).coerceIn(0, 8)
            ((ours[i].toInt() xor theirs[i].toInt()) and (255 shl (8 - bits) and 255)) == 0
        }
    }
}

private fun Inet4Address.isPrivateLan() = isSiteLocalAddress || isLinkLocalAddress

private fun pcNetworks(): List<PcNetwork> =
    NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
        .flatMap { network ->
            network.interfaceAddresses.mapNotNull { link ->
                val ip = link.address as? Inet4Address ?: return@mapNotNull null
                val prefix = link.networkPrefixLength.toInt()
                if (!ip.isPrivateLan() || prefix !in 1..32) null else PcNetwork(network, ip, prefix)
            }
        }.distinct()

internal class PcLedgerServer(private val context: Context, private val data: PcLedgerApi) {
    private val browserFonts = mapOf(
        "/pretendard.ttf" to lazy { loadBrowserFont(com.heforgor.moneynote.R.font.pretendard_regular) },
        "/pretendard-medium.ttf" to lazy { loadBrowserFont(com.heforgor.moneynote.R.font.pretendard_medium) },
        "/pretendard-semibold.ttf" to lazy { loadBrowserFont(com.heforgor.moneynote.R.font.pretendard_semibold) },
        "/pretendard-bold.ttf" to lazy { loadBrowserFont(com.heforgor.moneynote.R.font.pretendard_bold) },
    )

    private fun loadBrowserFont(resourceId: Int): ByteArray {
        val font = android.util.TypedValue()
        context.resources.getValue(resourceId, font, true)
        return java.util.zip.ZipFile(context.applicationInfo.sourceDir).use { apk ->
            val entry = apk.getEntry(font.string.toString()) ?: throw IOException("PC font resource is missing")
            apk.getInputStream(entry).use { it.readBytes() }
        }
    }

    private val state = MutableStateFlow(PcConnection())
    val connection = state.asStateFlow()
    private var running: Running? = null

    @Synchronized fun start() {
        if (running != null || !pcNetworkGranted(context)) return
        val service = Running()
        running = service
        state.value = PcConnection(active = true)
        service.scope.launch { listen(service) }
    }

    @Synchronized fun stop(error: String? = null) {
        running?.close()
        running = null
        state.value = PcConnection(error = error)
    }

    @Synchronized private fun update(service: Running, value: PcConnection) {
        if (running === service) state.value = value
    }

    @Synchronized private fun finish(service: Running, error: String?) {
        if (running === service) stop(error)
    }

    private class Running {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pairing = PcPairing()
        val listener = ServerSocket()
        val clients = mutableSetOf<Socket>()
        val advertised = java.util.concurrent.ConcurrentHashMap.newKeySet<Inet4Address>()
        val permits = Semaphore(6)
        @Synchronized fun add(socket: Socket): Boolean {
            if (listener.isClosed || !permits.tryAcquire()) return false
            clients.add(socket)
            return true
        }
        @Synchronized fun remove(socket: Socket) { if (clients.remove(socket)) permits.release() }
        @Synchronized fun close() {
            scope.cancel()
            runCatching { listener.close() }
            clients.forEach { runCatching { it.close() } }
        }
    }

    private fun listen(service: Running) {
        try {
            val networks = pcNetworks()
            if (networks.isEmpty()) {
                finish(service, "연결 가능한 로컬 IPv4 주소가 없습니다.")
                return
            }
            val listener = service.listener
            listener.reuseAddress = true
            listener.bind(InetSocketAddress(InetAddress.getByAddress(ByteArray(4)), PC_PORT), 16)
            listener.soTimeout = 1_000
            val urls = networks.map { "http://${it.address.hostAddress}:${listener.localPort}" }
            val addresses = networks.map { it.address }.toSet()
            networks.distinctBy { it.network.index }.forEach { link ->
                service.scope.launch {
                    advertisePcHost(context, link.network, link.address, addresses, link::includes) { enabled ->
                        if (enabled) service.advertised.add(link.address) else service.advertised.remove(link.address)
                    }
                }
            }
            while (service.scope.isActive) {
                if (!pcNetworkGranted(context) || pcNetworks().toSet() != networks.toSet()) {
                    finish(service, "네트워크 또는 접근 권한이 변경되었습니다.")
                    return
                }
                val (paired, pin) = service.pairing.status()
                if (!paired && pin == null) {
                    finish(service, "연결 시간이 만료되었거나 인증 시도 한도를 초과했습니다.")
                    return
                }
                val namedAddress = if (service.advertised.isEmpty()) null else "http://$PC_HOST:${listener.localPort}"
                update(service, PcConnection(urls, pin, paired, active = true, namedAddress = namedAddress))
                val client = try { listener.accept() } catch (_: SocketTimeoutException) { continue }
                val lan = networks.firstOrNull { it.address == client.localAddress && it.includes(client.inetAddress) }
                if (lan == null || !service.add(client)) {
                    client.close()
                    continue
                }
                service.scope.launch {
                    val timeout = launch { delay(15_000); runCatching { client.close() } }
                    try {
                        client.use { handle(it, service.pairing, lan.address in service.advertised) }
                    } catch (_: IOException) {
                        // A disconnected browser has no response channel.
                    } finally {
                        timeout.cancel()
                        service.remove(client)
                    }
                }
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (_: BindException) {
            finish(service, "8080 포트를 사용할 수 없습니다. 다른 서버를 종료한 뒤 다시 시도하세요.")
        } catch (_: Exception) {
            finish(service, "PC 연결 서버를 시작하거나 유지할 수 없습니다.")
        } finally {
            service.close()
        }
    }

    private suspend fun handle(socket: Socket, pairing: PcPairing, mdns: Boolean) {
        socket.soTimeout = 1_500
        var response = try {
            val request = readPcRequest(socket)
            val origin = pcOrigin(request.headers["host"], socket.localAddress.hostAddress.orEmpty(), mdns)
            when {
                origin == null -> PcResponse.problem(403, "접근할 수 없는 주소입니다.")
                request.headers["sec-fetch-site"] in setOf("cross-site", "same-site") -> PcResponse.problem(403, "외부 요청입니다.")
                request.target.startsWith("/api/") -> api(request, origin, socket.inetAddress.hostAddress.orEmpty(), pairing)
                request.method != "GET" -> PcResponse.problem(405, "지원하지 않는 요청입니다.")
                else -> static(request.target)
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: PcProblem) {
            PcResponse.problem(ex.status, ex.message.orEmpty())
        } catch (_: JSONException) {
            PcResponse.problem(400, "입력 형식을 확인하세요.")
        } catch (_: IllegalArgumentException) {
            PcResponse.problem(400, "입력값을 확인하세요.")
        } catch (_: java.time.DateTimeException) {
            PcResponse.problem(400, "날짜와 시간을 확인하세요.")
        } catch (_: IOException) {
            PcResponse.problem(400, "요청을 읽을 수 없습니다.")
        } catch (_: Exception) {
            PcResponse.problem(500, "요청을 처리하지 못했습니다.")
        }
        currentCoroutineContext().ensureActive()
        if (!pcNetworkGranted(context)) response = PcResponse.problem(403, "네트워크 권한이 해제되었습니다.")
        socket.getOutputStream().apply { write(response.headers()); write(response.body); flush() }
    }

    private suspend fun api(request: PcRequest, origin: String, peer: String, pairing: PcPairing): PcResponse {
        if (!pcNetworkGranted(context) || request.headers["x-moneynote"] != "1" ||
            (request.headers["origin"] != null && request.headers["origin"] != origin) ||
            (request.method == "POST" && (request.headers["origin"] != origin ||
                request.headers["content-type"]?.substringBefore(';') != "application/json"))) {
            return PcResponse.problem(403, "허용되지 않은 요청입니다.")
        }
        if (request.target == "/api/pair" && request.method == "POST") {
            val token = pairing.pair(JSONObject(request.body).getString("pin"), peer)
                ?: return PcResponse.problem(if (pairing.throttled() || !pairing.canPair()) 429 else 401,
                    "인증번호를 확인하고 잠시 후 다시 시도하세요.")
            return PcResponse.json(JSONObject().put("ok", true),
                "moneynote=$token; HttpOnly; SameSite=Strict; Path=/api; Max-Age=3600")
        }
        val token = request.headers["cookie"]?.split(';')?.map(String::trim)?.singleOrNull { it.startsWith("moneynote=") }
            ?.substringAfter('=')
        if (!pairing.trusted(token, peer)) return PcResponse.problem(401, "휴대폰에서 PC 연결을 시작하세요.")
        return PcResponse.json(data.handle(request.method, request.target, request.body))
    }

    private fun static(path: String): PcResponse {
        browserFonts[path]?.let { return PcResponse(200, "font/ttf", it.value) }
        val (file, type) = when (path) {
            "/" -> "index.html" to "text/html; charset=utf-8"
            "/style.css" -> "style.css" to "text/css; charset=utf-8"
            "/app.js" -> "app.js" to "text/javascript; charset=utf-8"
            else -> return PcResponse.problem(404, "없는 페이지입니다.")
        }
        return PcResponse(200, type, context.assets.open("pc/$file").use { it.readBytes() })
    }
}

internal fun pcOrigin(host: String?, localIp: String, mdns: Boolean): String? = when {
    host == "$localIp:$PC_PORT" -> "http://$host"
    mdns && host.equals("$PC_HOST:$PC_PORT", ignoreCase = true) -> "http://$PC_HOST:$PC_PORT"
    else -> null
}

internal class PcProblem(val status: Int, message: String) : IllegalArgumentException(message)
private data class PcRequest(val method: String, val target: String, val headers: Map<String, String>, val body: String)

private fun readPcRequest(socket: Socket): PcRequest {
    val input = BufferedInputStream(socket.getInputStream())
    val deadline = System.nanoTime() + 5_000_000_000L
    fun nextByte(): Int {
        if (System.nanoTime() > deadline) throw PcProblem(408, "요청 시간이 초과되었습니다.")
        return input.read().takeIf { it >= 0 } ?: throw IOException("Incomplete request")
    }
    fun line(): String {
        val bytes = ByteArrayOutputStream()
        while (bytes.size() < 4_096) {
            val value = nextByte()
            if (value == 13 && nextByte() == 10) return bytes.toString("US-ASCII")
            if (value < 32 || value > 126) break
            bytes.write(value)
        }
        throw PcProblem(400, "잘못된 요청 헤더입니다.")
    }

    val parts = line().split(' ')
    if (parts.size != 3 || parts[0] !in setOf("GET", "POST") || parts[2] != "HTTP/1.1" ||
        !parts[1].startsWith('/') || parts[1].startsWith("//")) throw PcProblem(400, "잘못된 요청입니다.")
    val headers = mutableMapOf<String, String>()
    var size = 0
    while (true) {
        val row = line()
        if (row.isEmpty()) break
        size += row.length
        val name = row.substringBefore(':').lowercase(Locale.ROOT)
        if (size > 12_000 || ':' !in row || !name.matches(Regex("[a-z0-9-]+")) ||
            headers.put(name, row.substringAfter(':').trim()) != null) throw PcProblem(400, "잘못된 요청 헤더입니다.")
    }
    val length = headers["content-length"]?.let { it.toIntOrNull() ?: -1 } ?: 0
    if (length !in 0..32_768 || "transfer-encoding" in headers ||
        (parts[0] == "GET" && length > 0) || "expect" in headers) throw PcProblem(400, "요청 내용을 확인하세요.")
    val bytes = ByteArray(length) { nextByte().toByte() }
    return PcRequest(parts[0], parts[1], headers, bytes.toString(Charsets.UTF_8))
}

private data class PcResponse(val status: Int, val type: String, val body: ByteArray, val cookie: String? = null) {
    fun headers() = buildString {
        val reason = when (status) {
            200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"
            405 -> "Method Not Allowed"; 408 -> "Request Timeout"; 409 -> "Conflict"; 429 -> "Too Many Requests"
            else -> "Internal Server Error"
        }
        append("HTTP/1.1 $status $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n")
        append("Connection: close\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n")
        append("X-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\n")
        append("Content-Security-Policy: default-src 'none'; script-src 'self'; style-src 'self'; font-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'\r\n")
        cookie?.let { append("Set-Cookie: $it\r\n") }
        append("\r\n")
    }.toByteArray(Charsets.US_ASCII)

    companion object {
        fun json(json: JSONObject, cookie: String? = null) =
            PcResponse(200, "application/json; charset=utf-8", json.toString().toByteArray(), cookie)
        fun problem(status: Int, message: String) =
            PcResponse(status, "application/json; charset=utf-8", JSONObject().put("error", message).toString().toByteArray())
    }
}
