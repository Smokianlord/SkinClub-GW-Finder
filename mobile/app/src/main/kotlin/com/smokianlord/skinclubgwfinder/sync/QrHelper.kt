package com.smokianlord.skinclubgwfinder.sync

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.smokianlord.skinclubgwfinder.data.SimpleJson
import com.smokianlord.skinclubgwfinder.model.QrSyncPayload
import java.util.EnumMap

object QrHelper {
    fun generateQrBitmap(content: String, sizePx: Int = 520): Bitmap {
        val writer = QRCodeWriter()
        val matrix = writer.encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        for (x in 0 until sizePx) {
            for (y in 0 until sizePx) {
                bmp.setPixel(x, y, if (matrix.get(x, y)) 0xFF121026.toInt() else Color.WHITE)
            }
        }
        return bmp
    }

    fun decodeYuvQr(yuvBytes: ByteArray, width: Int, height: Int): String? {
        return try {
            val source = PlanarYUVLuminanceSource(
                yuvBytes,
                width,
                height,
                0,
                0,
                width,
                height,
                false
            )
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
                put(DecodeHintType.POSSIBLE_FORMATS, listOf(BarcodeFormat.QR_CODE))
                put(DecodeHintType.TRY_HARDER, true)
            }
            MultiFormatReader().decode(bitmap, hints).text
        } catch (_: Exception) {
            null
        }
    }

    fun buildQrJson(
        userId: String,
        userName: String,
        deviceId: String,
        token: String,
        urls: List<String>,
        port: Int = 47821
    ): String {
        val map = linkedMapOf<String, Any?>(
            "v" to 2,
            "kind" to "skinclub-gw-sync",
            "userId" to userId,
            "userName" to userName,
            "deviceId" to deviceId,
            "token" to token,
            "urls" to urls,
            "port" to port
        )
        return SimpleJson.stringify(map)
    }

    fun parseQrPayload(raw: String): QrSyncPayload? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return QrSyncPayload(
                version = 1,
                userId = "",
                userName = "",
                deviceId = "",
                token = "",
                urls = listOf(trimmed.trimEnd('/')),
                port = 47821
            )
        }
        return try {
            val obj = SimpleJson.parseObject(trimmed)
            val kind = obj["kind"] as? String
            if (kind != null && kind != "skinclub-gw-sync") return null
            @Suppress("UNCHECKED_CAST")
            val urls = (obj["urls"] as? List<Any?>).orEmpty()
                .mapNotNull { it as? String }
                .map { it.trim().trimEnd('/') }
                .filter { it.isNotEmpty() }
            if (urls.isEmpty()) return null
            QrSyncPayload(
                version = (obj["v"] as? Number)?.toInt() ?: 2,
                userId = (obj["userId"] as? String).orEmpty(),
                userName = (obj["userName"] as? String).orEmpty(),
                deviceId = (obj["deviceId"] as? String).orEmpty(),
                token = (obj["token"] as? String).orEmpty(),
                urls = urls,
                port = (obj["port"] as? Number)?.toInt() ?: 47821
            )
        } catch (_: Exception) {
            null
        }
    }
}
