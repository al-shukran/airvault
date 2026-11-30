package app.lensly.core.vault

import java.security.MessageDigest

/**
 * The mark that the promotion marker holds for the `unlock.bin` in place, under [label] ("pending" or "claimed"), made with [keys] in the
 * format that `Vault` writes. A test computes it to read the marker, since the marker holds no digest in plain.
 */
fun promotionMarkOf(layout: VaultLayout, keys: KeystoreBackend, label: String): ByteArray =
    keys.slotMac("lensly-promote-v1|$label|${VaultKeyFile.digestOf(layout.vaultKey.readBytes())}".toByteArray(Charsets.US_ASCII))

/** True when the marker is the pending or claimed mark of the `unlock.bin` in place, that is, a promotion is pending for the vault. */
fun promotionMarkedIn(layout: VaultLayout, keys: KeystoreBackend): Boolean {
    val marker = layout.promotionMarker.readBytes()
    return listOf("pending", "claimed").any { MessageDigest.isEqual(marker, promotionMarkOf(layout, keys, it)) }
}
