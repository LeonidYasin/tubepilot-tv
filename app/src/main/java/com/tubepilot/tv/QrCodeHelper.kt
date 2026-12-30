package com.tubepilot.tv

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.net.URLEncoder

/**
 * Generates crisp scannable QR bitmaps offline via ZXing core for LAN companion flows.
 */
object QrCodeHelper {

    fun buildCookiesCompanionUrl(hostIp: String, port: Int, token: String): String =
        buildCompanionUrl(hostIp, port, "/cookies", token)

    fun buildRemoteCompanionUrl(hostIp: String, port: Int, token: String): String =
        buildCompanionUrl(hostIp, port, "/remote", token)

    fun buildRemoteLoginUrl(hostIp: String, port: Int, token: String): String {
        val base = buildCompanionUrl(hostIp, port, "/remote", token)
        return if (base.contains("?")) "$base&focus=login" else "$base?focus=login"
    }

    private fun buildCompanionUrl(hostIp: String, port: Int, path: String, token: String): String {
        val cleanIp = hostIp.trim().ifBlank { "127.0.0.1" }
        val cleanTok = token.trim()
        val encodedTok = if (cleanTok.isNotEmpty()) URLEncoder.encode(cleanTok, "UTF-8") else ""
        return if (encodedTok.isNotEmpty()) {
            "http://$cleanIp:$port$path?token=$encodedTok"
        } else {
            "http://$cleanIp:$port$path"
        }
    }

    fun encodeBinaryMatrix(content: String, sizePx: Int = 360): BooleanArray {
        val hints = mapOf(
            EncodeHintType.MARGIN to 2,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val bits = BooleanArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            for (x in 0 until sizePx) {
                bits[y * sizePx + x] = matrix.get(x, y)
            }
        }
        return bits
    }

    fun renderQrBitmap(content: String, sizePx: Int = 360): Bitmap {
        val bits = encodeBinaryMatrix(content, sizePx)
        val pixels = IntArray(sizePx * sizePx) { idx ->
            if (bits[idx]) 0xFF0D1117.toInt() else 0xFFFFFFFF.toInt()
        }
        return Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888)
    }
}
