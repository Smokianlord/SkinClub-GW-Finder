package com.smokianlord.skinclubgwfinder.sync

import com.smokianlord.skinclubgwfinder.data.ActivityLog
import com.smokianlord.skinclubgwfinder.data.JsonCodec
import com.smokianlord.skinclubgwfinder.data.SimpleJson
import com.smokianlord.skinclubgwfinder.model.AppData
import com.smokianlord.skinclubgwfinder.model.JoinedEditRecord
import com.smokianlord.skinclubgwfinder.model.QrSyncPayload
import com.smokianlord.skinclubgwfinder.model.SyncResponseInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets

object SyncClient {
    fun buildUsbUrl(port: Int): String = "http://127.0.0.1:$port"

    suspend fun checkBridge(baseUrl: String): Boolean = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isEmpty()) return@withContext false
        var conn: HttpURLConnection? = null
        try {
            conn = (URI("$cleanBase/ping").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2000
                readTimeout = 2000
            }
            conn.responseCode in 200..299
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun syncWithQrPayload(
        qr: QrSyncPayload,
        userId: String,
        userName: String,
        deviceId: String,
        localData: AppData,
        joinedEdits: Map<String, JoinedEditRecord>
    ): SyncResponseInfo {
        var lastError: Exception? = null
        for (url in qr.urls) {
            try {
                return syncWithEndpoint(
                    baseUrl = url,
                    deviceId = deviceId,
                    localData = localData,
                    joinedEdits = joinedEdits,
                    userId = userId,
                    userName = userName,
                    token = qr.token
                )
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw (lastError ?: IOException("No reachable URL in QR payload"))
    }

    suspend fun syncWithEndpoint(
        baseUrl: String,
        deviceId: String,
        localData: AppData,
        joinedEdits: Map<String, JoinedEditRecord>,
        userId: String = "",
        userName: String = "",
        token: String = ""
    ): SyncResponseInfo = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isEmpty()) throw IOException("Sync URL is empty")
        ActivityLog.write("SYNC", "Connecting to sync endpoint $cleanBase ...")
        val payload = JsonCodec.encodeSyncRequest(
            deviceId = deviceId,
            data = localData,
            joinedEdits = joinedEdits,
            userId = userId,
            userName = userName,
            token = token
        )

        val conn = (URI("$cleanBase/sync").toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 4500
            readTimeout = 15000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (token.isNotBlank()) setRequestProperty("X-Sync-Token", token)
        }
        try {
            conn.outputStream.use { os ->
                os.write(payload.toByteArray(StandardCharsets.UTF_8))
            }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                throw IOException("Sync server returned HTTP $code: ${body.take(200)}")
            }

            val root = SimpleJson.parseObject(body)
            val appDataJson = SimpleJson.stringify(root["AppData"])
            val remoteData = JsonCodec.decodeAppData(appDataJson)

            @Suppress("UNCHECKED_CAST")
            val remoteEditsMap = (root["JoinedEdits"] as? Map<String, Any?>).orEmpty().mapNotNull { (k, v) ->
                val obj = v as? Map<String, Any?> ?: return@mapNotNull null
                val updatedAt = obj["UpdatedAt"] as? String ?: return@mapNotNull null
                val joined = obj["Joined"] as? Boolean ?: false
                k to JoinedEditRecord(joined = joined, updatedAt = updatedAt)
            }.toMap()

            val merged = SyncMerger.merge(localData, remoteData, joinedEdits, remoteEditsMap)
            val pcRunning = (root["PcAppRunning"] as? Boolean) ?: false
            val pendingQueued = (root["PendingQueuedOnPc"] as? Boolean) ?: false
            val serverMessage = (root["Message"] as? String).orEmpty()
            val pcHistoryLimit = (root["PcHistoryLimit"] as? Number)?.toInt()
            val respUserId = (root["UserId"] as? String).orEmpty()
            val respUserName = (root["UserName"] as? String).orEmpty()

            ActivityLog.write(
                "SYNC",
                "Sync complete: +${merged.addedFromRemote} new, ${merged.updatedCount} updated, ${merged.mergedData.quizzes.size} quizzes. $serverMessage"
            )
            SyncResponseInfo(
                mergedData = merged.mergedData,
                pcRunning = pcRunning,
                pendingQueuedOnPc = pendingQueued,
                message = serverMessage,
                addedFromPc = merged.addedFromRemote,
                updatedItems = merged.updatedCount,
                quizzesCount = merged.mergedData.quizzes.size,
                pcHistoryLimit = pcHistoryLimit,
                userId = respUserId,
                userName = respUserName
            )
        } finally {
            conn.disconnect()
        }
    }
}
