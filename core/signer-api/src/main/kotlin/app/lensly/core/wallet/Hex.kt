package app.lensly.core.wallet

import app.airvault.core.model.hexText

/** Lowercase hex without a 0x prefix, as [hexText] writes it. */
fun ByteArray.toHex(): String = hexText(this)
