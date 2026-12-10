package app.lumio.pair

import app.lensly.app.addressKeyOf
import app.lensly.app.export.LabelledPairingGolden
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.ur.UrScanner
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.WalletRecordNames
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The wallets that Lumio 1.1.0 stored stay readable after an update, so the owner does not pair again, and a code from Lensly 1.3.0 still pairs.
 * The records below are the bytes that the writer of the lumio-v1.1.0 tag produced for a wallet "Demo" with two Ethereum accounts and one Solana account.
 */
class PairedWalletsV1_1RecordsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val session by lazy {
        VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() })
    }

    @Test
    fun aWalletThatLumio1_1Wrote_loadsAndNamesItsAccountsAsBefore() {
        val id = session.createWallet()
        session.putRecords(
            id,
            mapOf(
                WalletRecordNames.META to hex(META_1_1),
                WalletRecordNames.account(0) to hex(ACCOUNT_0_1_1),
                WalletRecordNames.account(1) to hex(ACCOUNT_1_1_1),
                WalletRecordNames.SOLANA to hex(SOLANA_1_1),
            ),
            emptyList(),
        )

        val wallet = PairedWallets.list(session).single()
        val own = ownAccountsOf(listOf(wallet))

        assertEquals("Demo", wallet.name)
        assertEquals("Demo", wallet.autoNameBase)
        // Lumio 1.1.0 kept the addresses in the META record; the current layout keeps each in its account record (#2048).
        assertEquals(listOf("0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", "0x94142B4f665316D3304C3a595ec83aC9C8046598"), wallet.evmAddresses)
        assertEquals(listOf("Savings", null), wallet.evmAccounts.map { it.name })
        assertEquals(listOf("cold", "Long term"), listOf(wallet.evmAccounts[0].label, wallet.evmAccounts[0].group))
        assertEquals(listOf("Demo 0", "Demo 1"), wallet.evmAccounts.map { own[addressKeyOf(it.address)]?.autoName })
        assertEquals(1, wallet.solana.size)
        assertNull(wallet.solanaNameAt(0))
    }

    @Test
    fun theFirstReadRewritesTheWalletSoARecordThatDoesNotOpenLaterReadsAsUnreadable() {
        for (name in listOf(WalletRecordNames.BITCOIN, WalletRecordNames.SOLANA, WalletRecordNames.ALGORAND)) {
            val layout = VaultLayout(tmp.newFolder())
            val session = VaultSession(layout, MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() })
            val id = storeEveryChain(session)
            val read = PairedWallets.list(session).single()
            assertEquals(name, listOf(1, 1, 1), listOf(read.bitcoin.size, read.solana.size, read.algorand.size))

            // One byte of the sealed file changes (its tag), so the record no longer opens and reads as absent.
            val file = layout.walletRecordFile(id, name)
            file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })
            PairedWallets.forget(session)

            assertTrue("$name: the wallet is not listed with its accounts missing", PairedWallets.list(session).isEmpty())
            assertEquals(name, listOf(id), session.listWallets())
        }
    }

    @Test
    fun theRewriteKeepsEveryAccountAndUnnamedAccountsKeepTheirAccountNumber() {
        val id = storeEveryChain(session)
        val before = PairedWallets.list(session).single()
        PairedWallets.forget(session)
        val after = PairedWallets.list(session).single()

        assertEquals(NO_NAMES_VERSION, session.getRecord(id, WalletRecordNames.META)!![0])
        assertEquals(listOf<Byte>(5, 5), listOf(0, 1).map { session.getRecord(id, WalletRecordNames.account(it))!![0] })
        assertEquals(listOf(before.name, before.autoNameBase, before.fingerprint, before.createdAtMs), listOf(after.name, after.autoNameBase, after.fingerprint, after.createdAtMs))
        assertEquals(before.evmAccounts, after.evmAccounts)
        assertEquals(listOf("Savings", null), after.evmAccounts.map { it.name })
        assertEquals(before.bitcoin.map { it.descriptor }, after.bitcoin.map { it.descriptor })
        assertArrayEquals(before.solana.single(), after.solana.single())
        assertArrayEquals(before.algorand.single(), after.algorand.single())
        // No name beyond the Auto-Name, as Lumio 1.1.0 showed them: the account list names each one by its number.
        assertEquals(listOf(emptyList<String?>(), emptyList(), emptyList()), listOf(after.bitcoinNames, after.solanaNames, after.algorandNames))
        assertEquals(listOf<String?>(null, null, null), listOf(after.bitcoinNameAt(0), after.solanaNameAt(0), after.algorandNameAt(0)))
    }

    @Test
    fun aMetaRecordChangedSinceTheReadStopsTheRewrite() {
        val id = storeEveryChain(session)
        // Another creation time: a META record of Lumio 1.1.0 that differs from the one the read decoded.
        val changed = hex(META_1_1).also { it[12] = (it[12] + 1).toByte() }
        PairedWallets.rewriteHook = { locked -> if (!locked) session.putRecords(id, mapOf(WalletRecordNames.META to changed), emptyList()) }
        try {
            PairedWallets.list(session)
        } finally {
            PairedWallets.rewriteHook = null
        }

        assertArrayEquals(changed, session.getRecord(id, WalletRecordNames.META))
        assertArrayEquals(hex(ACCOUNT_0_1_1), session.getRecord(id, WalletRecordNames.account(0)))
        assertArrayEquals(hex(ACCOUNT_1_1_1), session.getRecord(id, WalletRecordNames.account(1)))

        // The next read rewrites the wallet as it now is.
        PairedWallets.forget(session)
        val wallet = PairedWallets.list(session).single()
        assertEquals(NO_NAMES_VERSION, session.getRecord(id, WalletRecordNames.META)!![0])
        assertEquals(PairRecords.decodeMeta(changed).createdAtMs, wallet.createdAtMs)
    }

    @Test
    fun aWriteBetweenTheCheckAndTheRewriteWaitsForTheRewrite() {
        val id = storeEveryChain(session)
        val changed = hex(META_1_1).also { it[12] = (it[12] + 1).toByte() }
        var other: Thread? = null
        var otherWaited = false
        // Another thread writes the META record (as a pairing would) after the rewrite found it unchanged and before the rewrite writes.
        PairedWallets.rewriteHook = { locked ->
            if (locked) {
                other = Thread { session.putRecords(id, mapOf(WalletRecordNames.META to changed), emptyList()) }.also { it.start() }
                other!!.join(500)
                otherWaited = other!!.isAlive
            }
        }
        try {
            assertEquals(2, PairedWallets.list(session).single().evmAccounts.size)
        } finally {
            PairedWallets.rewriteHook = null
        }
        other!!.join(10_000)

        assertTrue("the other write waits for the session lock that the rewrite holds", otherWaited)
        // The other write lands after the rewrite, so the rewrite never writes over it.
        assertArrayEquals(changed, session.getRecord(id, WalletRecordNames.META))
    }

    @Test
    fun aRewriteThatCannotWriteChangesNothingAndTheReadStillReturnsTheWallet() {
        val keys = MemoryKeystore()
        val vaultKey = ByteArray(32) { (it * 7 + 3).toByte() }
        val cases = mapOf<String, (VaultSession, VaultLayout, String) -> Unit>(
            "locked session" to { session, _, _ -> session.close() },
            // A directory where an account record's file is cannot be replaced: putRecords throws an IOException and puts the other files back.
            "file error" to { _, layout, id -> layout.walletRecordFile(id, WalletRecordNames.account(1)).apply { delete(); mkdir(); resolve("x").writeText("x") } },
        )
        for ((case, fail) in cases) {
            val layout = VaultLayout(tmp.newFolder())
            val session = VaultSession(layout, keys, vaultKey.copyOf())
            val id = storeEveryChain(session)
            PairedWallets.rewriteHook = { locked -> if (!locked) fail(session, layout, id) }
            val wallet = try {
                PairedWallets.list(session).single()
            } finally {
                PairedWallets.rewriteHook = null
            }
            assertEquals(case, listOf(2, 1, 1, 1), listOf(wallet.evmAccounts.size, wallet.bitcoin.size, wallet.solana.size, wallet.algorand.size))

            val reopened = VaultSession(layout, keys, vaultKey.copyOf())
            assertArrayEquals(case, hex(META_1_1), reopened.getRecord(id, WalletRecordNames.META))
            assertArrayEquals(case, hex(ACCOUNT_0_1_1), reopened.getRecord(id, WalletRecordNames.account(0)))
        }
    }

    @Test
    fun aWalletRemovedSinceTheReadIsNotWrittenAgain() {
        val id = storeEveryChain(session)
        PairedWallets.rewriteHook = { locked -> if (!locked) PairedWallets.delete(session, id) }
        try {
            PairedWallets.list(session)
        } finally {
            PairedWallets.rewriteHook = null
        }

        assertNull(session.getRecord(id, WalletRecordNames.META))
        assertNull(session.getRecord(id, WalletRecordNames.account(0)))
        PairedWallets.forget(session)
        assertTrue(PairedWallets.list(session).isEmpty())
    }

    /** The records of a wallet that Lumio 1.1.0 wrote, with one Bitcoin, one Solana and one Algorand account. The chain records kept their layout since. */
    private fun storeEveryChain(session: VaultSession): String {
        val id = session.createWallet()
        val bitcoin = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, 0).watchOnly()
        session.putRecords(
            id,
            mapOf(
                WalletRecordNames.META to hex(META_1_1),
                WalletRecordNames.account(0) to hex(ACCOUNT_0_1_1),
                WalletRecordNames.account(1) to hex(ACCOUNT_1_1_1),
                WalletRecordNames.BITCOIN to PairRecords.encodeBitcoin(listOf(bitcoin)),
                WalletRecordNames.SOLANA to hex(SOLANA_1_1),
                WalletRecordNames.ALGORAND to PairRecords.encodeAlgorand(listOf(ByteArray(32) { (it + 40).toByte() })),
            ),
            emptyList(),
        )
        return id
    }

    @Test
    fun aCodeFromLensly1_3_0KeepsItsAutoNameBase() {
        val scanner = UrScanner()
        LabelledPairingGolden.LENSLY_1_3_0_FRAMES.forEach { scanner.receive(it) }

        PairedWallets.save(session, PairImport.of(requireNotNull(scanner.result())), nowMs = 1L)
        val wallet = PairedWallets.list(session).single()

        assertEquals("Savings", wallet.autoNameBase)
        assertEquals(listOf("Cold", "Savings 1"), wallet.evmAccounts.map { it.name })
    }

    private fun hex(text: String): ByteArray = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private companion object {
        const val NO_NAMES_VERSION: Byte = 8
        const val META_1_1 = "04123456780000018bcfe568000444656d6f02307846323738634635394638326544636638373164363330463238456343383035366632354331" +
            "636462307839343134324234663636353331364433333034433361353935656338336143394338303436353938"
        const val ACCOUNT_0_1_1 = "0407536176696e677304636f6c64094c6f6e67207465726d"
        const val ACCOUNT_1_1_1 = "04000000"
        const val SOLANA_1_1 = "01010102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20"
    }
}
