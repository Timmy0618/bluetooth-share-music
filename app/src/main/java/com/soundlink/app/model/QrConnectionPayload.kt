package com.soundlink.app.model

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONObject

data class QrConnectionPayload(
    val name: String,
    val lanIp: String? = null,
    val port: Int = 45678,
    val hotspotSsid: String? = null,
    val hotspotPass: String? = null,
    val hotspotIp: String? = null
) {
    fun toQrString(): String {
        val obj = JSONObject()
        obj.put("app", "soundlink")
        obj.put("v", 1)
        obj.put("name", name)
        obj.put("port", port)
        if (!lanIp.isNullOrBlank() && lanIp != "127.0.0.1" && lanIp != "未知") {
            obj.put("lanIp", lanIp)
        }
        if (!hotspotSsid.isNullOrBlank()) {
            obj.put("ssid", hotspotSsid)
        }
        if (!hotspotPass.isNullOrBlank()) {
            obj.put("pass", hotspotPass)
        }
        if (!hotspotIp.isNullOrBlank()) {
            obj.put("hsIp", hotspotIp)
        }
        return obj.toString()
    }

    companion object {
        fun parse(raw: String): QrConnectionPayload? {
            return try {
                val obj = JSONObject(raw.trim())
                if (obj.optString("app") != "soundlink") return null
                QrConnectionPayload(
                    name = obj.optString("name", "SoundLink 裝置"),
                    lanIp = obj.optString("lanIp", "").ifBlank { null },
                    port = obj.optInt("port", 45678),
                    hotspotSsid = obj.optString("ssid", "").ifBlank { null },
                    hotspotPass = obj.optString("pass", "").ifBlank { null },
                    hotspotIp = obj.optString("hsIp", "").ifBlank { null }
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

object QrCodeBitmapGenerator {
    fun generate(content: String, sizePx: Int = 512): Bitmap? {
        return try {
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565)
            for (x in 0 until sizePx) {
                for (y in 0 until sizePx) {
                    bitmap.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
                }
            }
            bitmap
        } catch (_: Exception) {
            null
        }
    }
}
