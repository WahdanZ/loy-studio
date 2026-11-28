package io.github.wahdanz.deskpanel.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** deskpanel://add?u=<address>&c=<code>&n=<name>. A phone camera opens it in Desk Panel. */
fun pairingLink(address: String, code: String, name: String): String =
    Uri.Builder().scheme("deskpanel").authority("add")
        .appendQueryParameter("u", address)
        .appendQueryParameter("c", code)
        .appendQueryParameter("n", name)
        .build().toString()

fun pairingQr(address: String, code: String, name: String, size: Int = 480): ImageBitmap {
    val m = QRCodeWriter().encode(pairingLink(address, code, name), BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 2))
    val px = IntArray(size * size) { i -> if (m[i % size, i / size]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
}
