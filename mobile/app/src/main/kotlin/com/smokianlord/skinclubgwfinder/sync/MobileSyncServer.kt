package com.smokianlord.skinclubgwfinder.sync

import android.os.Build
import com.smokianlord.skinclubgwfinder.data.ActivityLog
import com.smokianlord.skinclubgwfinder.data.JsonCodec
import com.smokianlord.skinclubgwfinder.data.SimpleJson
import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.JoinedEditRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets

data class WirelessExportSnapshot(
    val userId: String,
    val userName: String,
    val deviceId: String,
    val pairToken: String,
    val expectedPcToken: String,
    val data: AppData,
    val joinedEdits: Map<String, JoinedEditRecord>,
    val revision: String,
    val syncRequested: Boolean
)

data class WirelessApplyPayload(
    val pcData: AppData,
    val pcEdits: Map<String, JoinedEditRecord>,
    val pcRunning: Boolean,
    val pendingQueuedOnPc: Boolean,
    val message: String,
    val pcHistoryLimit: Int?,
    val remoteUserId: String = "",
    val remoteUserName: String = ""
)

class MobileSyncServer(
    private val scope: CoroutineScope,
    private val getSnapshot: () -> WirelessExportSnapshot,
    private val onApplyFromRemote: suspend (WirelessApplyPayload) -> WirelessExportSnapshot,
    private val onRemotePinged: () -> Unit
) {
    private var acceptJob: Job? = null
    private var serverSocket: ServerSocket? = null
    private var currentPort: Int = 0

    val isRunning: Boolean
        get() = serverSocket != null && serverSocket?.isClosed == false

    fun start(port: Int) {
        if (isRunning && currentPort == port) return
        stop()
        currentPort = port
        acceptJob = scope.launch(Dispatchers.IO) {
            try {
                val ss = ServerSocket(port, 16, InetAddress.getByName("0.0.0.0"))
                ss.reuseAddress = true
                serverSocket = ss
                ActivityLog.write("SYNC", "Wireless QR listener active on port $port")
                while (isActive && !ss.isClosed) {
                    val client = try {
                        ss.accept()
                    } catch (_: Exception) {
                        break
                    }
                    launch(Dispatchers.IO) {
                        handleClient(client)
                    }
                }
            } catch (e: Exception) {
                ActivityLog.write("WARN", "Wireless listener stopped on port $port: ${e.message}")
            }
        }
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 10000
            val input = BufferedInputStream(s.getInputStream())
            val req = readHttpRequest(input) ?: return
            val output = s.getOutputStream()

            try {
                when {
                    req.method == "GET" && req.path == "/ping" -> {
                        onRemotePinged()
                        val snap = getSnapshot()
                        val map = linkedMapOf<String, Any?>(
                            "ok" to true,
                            "app" to "SkinClubGWMobile",
                            "userId" to snap.userId,
                            "userName" to snap.userName,
                            "deviceId" to snap.deviceId,
                            // No token here: anyone on the Wi-Fi can call /ping. The PC proves it is the
                            // paired one by sending its token to /export and /apply instead.
                            "paired" to snap.expectedPcToken.isNotBlank(),
                            "model" to "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                            "syncRequested" to snap.syncRequested,
                            "revision" to snap.revision
                        )
                        writeHttpResponse(output, 200, SimpleJson.stringify(map))
                    }
                    // There is deliberately no /qr endpoint: the QR payload holds this phone's pairing
                    // token, and anyone on the same Wi-Fi could have read it.
                    req.method == "GET" && req.path == "/export" -> {
                        onRemotePinged()
                        val snap = getSnapshot()
                        if (!isPairedPc(req, snap)) {
                            writeHttpResponse(output, 403, """{"ok":false,"error":"Pairing token required"}""")
                            return
                        }
                        val json = JsonCodec.encodeSyncRequest(
                            deviceId = snap.deviceId,
                            data = snap.data,
                            joinedEdits = snap.joinedEdits,
                            userId = snap.userId,
                            userName = snap.userName,
                            token = snap.pairToken
                        )
                        val root = SimpleJson.parseObject(json).toMutableMap()
                        root["Revision"] = snap.revision
                        writeHttpResponse(output, 200, SimpleJson.stringify(root))
                    }
                    req.method == "POST" && (req.path == "/apply" || req.path == "/sync") -> {
                        val snap = getSnapshot()
                        val root = SimpleJson.parseObject(req.body)
                        val reqToken = req.headers["x-sync-token"] ?: (root["Token"] as? String).orEmpty()

                        // /sync: another device that scanned this phone's QR code (its token).
                        // /apply: the paired PC pushing its merged list (the PC's token).
                        val allowed = if (req.path == "/sync") snap.pairToken.isNotBlank() && reqToken == snap.pairToken
                                      else isPairedPc(req, snap)
                        if (!allowed) {
                            writeHttpResponse(output, 403, """{"ok":false,"error":"Invalid QR token"}""")
                            return
                        }

                        val appDataJson = SimpleJson.stringify(root["AppData"])
                        val remoteData = JsonCodec.decodeAppData(appDataJson)
                        @Suppress("UNCHECKED_CAST")
                        val remoteEdits = (root["JoinedEdits"] as? Map<String, Any?>).orEmpty().mapNotNull { (k, v) ->
                            val obj = v as? Map<String, Any?> ?: return@mapNotNull null
                            val updatedAt = obj["UpdatedAt"] as? String ?: return@mapNotNull null
                            val joined = obj["Joined"] as? Boolean ?: false
                            k to JoinedEditRecord(joined = joined, updatedAt = updatedAt)
                        }.toMap()
                        val payload = WirelessApplyPayload(
                            pcData = remoteData,
                            pcEdits = remoteEdits,
                            pcRunning = (root["PcAppRunning"] as? Boolean) ?: false,
                            pendingQueuedOnPc = (root["PendingQueuedOnPc"] as? Boolean) ?: false,
                            message = (root["Message"] as? String).orEmpty(),
                            pcHistoryLimit = (root["PcHistoryLimit"] as? Number)?.toInt(),
                            remoteUserId = (root["UserId"] as? String).orEmpty(),
                            remoteUserName = (root["UserName"] as? String).orEmpty()
                        )
                        val updatedSnap = runBlocking { onApplyFromRemote(payload) }
                        if (req.path == "/sync") {
                            val respJson = JsonCodec.encodeSyncRequest(
                                deviceId = updatedSnap.deviceId,
                                data = updatedSnap.data,
                                joinedEdits = updatedSnap.joinedEdits,
                                userId = updatedSnap.userId,
                                userName = updatedSnap.userName
                            )
                            val respMap = SimpleJson.parseObject(respJson).toMutableMap()
                            respMap["ok"] = true
                            respMap["Message"] = "Synced with ${updatedSnap.userName} (${updatedSnap.userId})"
                            writeHttpResponse(output, 200, SimpleJson.stringify(respMap))
                        } else {
                            writeHttpResponse(output, 200, SimpleJson.stringify(mapOf("ok" to true, "revision" to updatedSnap.revision)))
                        }
                    }
                    else -> {
                        writeHttpResponse(output, 404, """{"ok":false,"error":"Not found"}""")
                    }
                }
            } catch (e: Exception) {
                ActivityLog.write("ERROR", "Wireless sync request failed: ${e.message}")
                writeHttpResponse(output, 500, SimpleJson.stringify(mapOf("ok" to false, "error" to (e.message ?: "Error"))))
            }
        }
    }

    // The PC this phone paired with (by scanning its QR code) sends that QR's token with each request.
    private fun isPairedPc(req: HttpRequestData, snap: WirelessExportSnapshot): Boolean {
        val token = req.headers["x-sync-token"].orEmpty()
        return snap.expectedPcToken.isNotBlank() && token == snap.expectedPcToken
    }

    private data class HttpRequestData(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String
    )

    private fun readHttpRequest(input: BufferedInputStream): HttpRequestData? {
        val headerBytes = ByteArrayOutputStream()
        var state = 0
        while (headerBytes.size() < 64 * 1024) {
            val b = input.read()
            if (b == -1) return null
            headerBytes.write(b)
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) break else if (b == '\r'.code) 1 else 0
                else -> 0
            }
        }
        val headerText = String(headerBytes.toByteArray(), StandardCharsets.US_ASCII)
        val lines = headerText.split("\r\n")
        val reqLine = lines.firstOrNull()?.trim().orEmpty()
        val parts = reqLine.split(' ')
        if (parts.size < 2) return null
        val method = parts[0].uppercase()
        val rawPath = parts[1].substringBefore('?')

        val headers = HashMap<String, String>()
        var contentLength = 0
        for (line in lines.drop(1)) {
            val idx = line.indexOf(':')
            if (idx > 0) {
                val k = line.substring(0, idx).trim().lowercase()
                val v = line.substring(idx + 1).trim()
                headers[k] = v
                if (k == "content-length") contentLength = v.toIntOrNull() ?: 0
            }
        }

        val bodyBytes = ByteArray(contentLength.coerceIn(0, 16 * 1024 * 1024))
        var offset = 0
        while (offset < bodyBytes.size) {
            val read = input.read(bodyBytes, offset, bodyBytes.size - offset)
            if (read <= 0) break
            offset += read
        }
        val body = String(bodyBytes, 0, offset, StandardCharsets.UTF_8)
        return HttpRequestData(method = method, path = rawPath, headers = headers, body = body)
    }

    private fun writeHttpResponse(output: java.io.OutputStream, status: Int, jsonBody: String) {
        val bodyBytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
        val statusText = when (status) {
            200 -> "OK"
            403 -> "Forbidden"
            404 -> "Not Found"
            else -> "Internal Server Error"
        }
        val headers = "HTTP/1.1 $status $statusText\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bodyBytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        output.write(headers.toByteArray(StandardCharsets.US_ASCII))
        output.write(bodyBytes)
        output.flush()
    }

    companion object {
        fun localWifiAddresses(): List<String> {
            val list = ArrayList<String>()
            try {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                            addr.hostAddress?.let { list.add(it) }
                        }
                    }
                }
            } catch (_: Exception) {
            }
            return list.distinct()
        }
    }
}
