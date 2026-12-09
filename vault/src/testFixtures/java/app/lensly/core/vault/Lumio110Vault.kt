package app.lensly.core.vault

/**
 * The vault files of Lumio 1.1.0, vault format 5, so tests can build the vault that release left on the phones it updates (#3059). At tag
 * lumio-v1.1.0 (commit 512552b00af4), `header.bin` and `unlock.bin` (shared/src/main/java/app/lensly/core/vault/VaultHeader.kt and
 * VaultLayout.kt) differ from those of the current format only in the version byte and in the labels that name it. The format 5 labels are
 * copied from that tag, not taken from the code under test: the header MAC label, the AADs of the two slot layers, and the HKDF info of the
 * slot's software key (Vault.kt).
 */
object Lumio110Vault {
    private const val FORMAT: Byte = 5
    private const val VERSION_INDEX = 4
    private const val NONCE_AND_TAG_BYTES = 32
    private val HEADER_LABEL = ascii("lensly.vault.header.v5")
    private val SOFTWARE_AAD = ascii("lensly.vault.key.sw.v5")
    private val HARDWARE_AAD = ascii("lensly.vault.key.hw.v5")
    private val SLOT_INFO = ascii("lensly-vault-slot-v5")

    /**
     * Rewrites the vault in [layout], of the current format, as Lumio 1.1.0 wrote it: `header.bin` and `unlock.bin` of format 5, each slot
     * that one of [passwords] opens sealed again under the format 5 labels with its nonce and tag kept, and any other slot as it was. The
     * failure state names the new key file, as a commit does.
     */
    fun rewrite(layout: VaultLayout, keys: VaultKeys, clock: Clock, vararg passwords: String) {
        val headerFile = layout.header.readBytes()
        val header = VaultHeader.decode(headerFile.copyOf(VaultHeader.FIELDS_BYTES))
        val fields = headerFile.copyOf(VaultHeader.FIELDS_BYTES).also { it[VERSION_INDEX] = FORMAT }
        layout.header.writeBytes(fields + keys.headerMac(HEADER_LABEL + fields))

        val keyFile = layout.vaultKey.readBytes()
        val prefix = keyFile.copyOf(VERSION_INDEX + 1).also { it[VERSION_INDEX] = FORMAT }
        val hardwareKey = keys.hardwareKey()
        var resealed = 0
        val slots = VaultKeyFile.decode(keyFile).slots.map { slot ->
            val sealed = VaultKeyFile.sealedPartOf(slot)
            val opened = passwords.firstNotNullOfOrNull { password ->
                val (current, old) = softKeys(keys, header, password)
                runCatching { Aead.open(current, VaultKeyFile.SOFTWARE_AAD, sealed) }.getOrNull()?.let { it to old }
            } ?: return@map slot
            val (hardwareWrapped, softKey) = opened
            val plain = Aead.openWithKeystore(hardwareKey, VaultKeyFile.HARDWARE_AAD, hardwareWrapped)
            resealed++
            slot.copyOf(NONCE_AND_TAG_BYTES) + Aead.seal(softKey, SOFTWARE_AAD, Aead.sealWithKeystore(hardwareKey, HARDWARE_AAD, plain))
        }
        check(resealed == passwords.size) { "Each password must open one slot." }
        val bytes = prefix + slots[0] + slots[1]
        layout.vaultKey.writeBytes(bytes)
        val store = FailureStore(layout.root, keys)
        store.recordKeyFile(store.load(clock), VaultKeyFile.digestOf(bytes), clock)
    }

    /** The software keys of [password] in the current format and in format 5. */
    private fun softKeys(keys: VaultKeys, header: VaultHeader, password: String): Pair<ByteArray, ByteArray> {
        val stretched = Argon2Kdf.derive(password.toCharArray(), header.salt, header.kdf)
        val ikm = stretched + keys.slotMac(stretched)
        val current = ascii("lensly-vault-slot-v$VAULT_FORMAT_VERSION")
        return hkdfSha256(ikm, null, current, VaultKeyFile.KEY_BYTES) to hkdfSha256(ikm, null, SLOT_INFO, VaultKeyFile.KEY_BYTES)
    }

    private fun ascii(text: String): ByteArray = text.toByteArray(Charsets.US_ASCII)
}
