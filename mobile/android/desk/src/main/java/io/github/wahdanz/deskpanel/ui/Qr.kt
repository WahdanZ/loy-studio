package io.github.wahdanz.deskpanel.ui

import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap

/** deskpanel://add?u=<address>&c=<code>&n=<name>. A phone camera opens it in Desk Panel. */
fun pairingLink(address: String, code: String, name: String): String =
    Uri.Builder().scheme("deskpanel").authority("add")
        .appendQueryParameter("u", address)
        .appendQueryParameter("c", code)
        .appendQueryParameter("n", name)
        .build().toString()

/** Temporary stub until QR pairing is removed in Step 4. */
fun pairingQr(address: String, code: String, name: String, size: Int = 480): ImageBitmap =
    ImageBitmap(size, size)
