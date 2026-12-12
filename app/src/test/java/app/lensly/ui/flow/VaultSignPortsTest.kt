package app.lensly.ui.flow

import android.content.Context
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmRequestBody
import app.airvault.chains.evm.signer.EvmRequestParser
import app.airvault.chains.evm.signer.HASHES_MISMATCH
import app.airvault.chains.evm.signer.EvmSigned
import app.airvault.chains.evm.signer.ParsedRequest
import app.airvault.chains.evm.signer.TypedDataParser
import app.airvault.chains.evm.signer.UnsignedTx
import app.airvault.chains.evm.signer.signedFields
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolanaRefusals
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.signer.SolanaRequestParser
import app.airvault.core.model.Approval
import app.airvault.core.model.ChainId
import app.airvault.chains.bitcoin.signer.BitcoinSigner
import app.airvault.chains.bitcoin.signer.BtcFeeThresholds
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.BtcRefusal
import app.airvault.chains.bitcoin.signer.SigningSourcePolicy
import app.airvault.chains.bitcoin.bitcoinManifest
import app.airvault.core.signer.KeyScopeViolation
import app.airvault.core.signer.RequestHeader
import app.airvault.core.signer.RequestKind
import app.airvault.core.signer.SignerRef
import app.lensly.app.export.partsOf
import app.lensly.app.EVM_FAMILY
import app.lensly.app.testVaultGate
import app.lensly.app.openVaultSession
import app.lensly.core.evm.EvmFixtures
import app.lensly.core.evm.TxSigner
import app.lensly.core.evm.TypedDataSigner
import app.lensly.core.parse.DECODE_TIME_UP
import app.lensly.core.parse.DecodeClock
import app.lensly.core.parse.ScanReply
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.DEFAULT_MAX_FRAGMENT
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.ur.PathStep
import app.lensly.core.ur.UrScanner
import app.lensly.core.ur.framesOf
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.HdWallet
import app.lensly.core.wallet.WalletKeyAccess
import com.sparrowwallet.hummingbird.UR
import app.airvault.core.model.checkLabels
import app.lensly.app.AppSettings
import app.lensly.app.DecoyVault
import app.lensly.app.SettingsStore
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import fr.acinq.bitcoin.psbt.Input
import fr.acinq.bitcoin.psbt.KeyPathWithMaster
import fr.acinq.bitcoin.psbt.Psbt
import app.airvault.core.signer.AppRequest
import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.bytesToSign
import app.airvault.chains.algorand.AlgoSignType
import app.airvault.chains.algorand.signer.AlgorandRefusals
import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.algorand.signer.AlgorandRequestParser
import app.airvault.core.signer.canonicalBytes
import app.airvault.core.signer.ParseOutcome
import app.lensly.app.UnreadableSecret
import app.lensly.app.UnreadableWallet
import app.lensly.app.VaultGate
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressBookStore
import app.lensly.app.WalletRecords
import app.lensly.app.WalletApp
import app.lensly.app.WalletStore
import app.lensly.app.secretReadSeam
import app.airvault.core.model.DisplayValue
import app.lensly.app.notesOf
import app.lensly.app.installAll
import app.lensly.app.sign.AppPrepared
import app.lensly.app.sign.AppReviewEntry
import app.lensly.app.sign.ReviewOutcome
import app.lensly.app.sign.ReviewRecord
import app.lensly.core.parse.ParserLimits
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.DuressResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.BulkCap
import app.lensly.core.wallet.Ed25519Signer
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.flow.SolanaRequestFixtures.REQUEST_ID
import app.lensly.ui.flow.SolanaRequestFixtures.legacyTransfer
import app.lensly.ui.flow.SolanaRequestFixtures.signatureOf
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.web3j.crypto.Hash
import org.web3j.crypto.RawTransaction
import org.web3j.crypto.TransactionEncoder
import org.web3j.utils.Numeric
import java.io.File
import java.math.BigInteger
import java.security.GeneralSecurityException
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The app's Review Record writer, and the Solana branch of the one sign flow's ports, against a real vault. A store that fails in a way the
 * writer does not name still becomes [ReviewNotSaved], so no unexpected exception reaches the sign flow.
 */
@RunWith(RobolectricTestRunner::class)
class VaultSignPortsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = RuntimeEnvironment.getApplication()
    private val words = List(23) { "abandon" } + "art"

    /** The passphrase of the second wallet: the same published words under another seed. */
    private val otherPassphrase = "TREZOR"

    @Test
    fun aStoreThatThrowsAnUnexpectedExceptionIsReportedAsReviewNotSaved() {
        val layout = VaultLayout(tmp.root)
        val session = openVaultSession(layout, ByteArray(32) { (it + 5).toByte() })
        try {
            val wallet = WalletStore(session).create(
                name = "MAIN",
                deviceGenerated = false,
                words = words,
                passphrase = null,
                nowMs = 1L,
            )
            val vault = Vault(
                VaultLayout(File(tmp.root, "vault")),
                MemoryKeystore(),
                FakeClock(),
                KdfParams(memoryKiB = 8 * 1024, iterations = 1),
            )
            val gate = testVaultGate(vault)
            gate.adopt(session, gate.unlockEpoch())
            val ports = VaultSignPorts(context, gate) { _, _, _ ->
                throw GeneralSecurityException("the store failed")
            }

            assertFailsWith<ReviewNotSaved> {
                runBlocking {
                    ports.recordApp(
                        AppReviewEntry(
                            wallet,
                            ReviewOutcome.REFUSED,
                            evmRequest(byteArrayOf(1, 2, 3), MONAD, dataType = DataType.PERSONAL_MESSAGE),
                            reviewed = null,
                            acknowledged = emptyList(),
                            refusal = "Refused",
                        ),
                    )
                }
            }
        } finally {
            session.close()
        }
    }

    /** A Solana check that throws is reported as a refusal, not as a crash, and nothing is signed. */
    @Test
    fun aSolanaCheckThatThrowsIsReportedAsARefusal() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(
                context,
                holderOf(session),
                checkSolana = { _, _, _, _, _ -> throw IllegalStateException("the check failed") },
            )
            val request = solanaRequest(legacyTransfer(ByteArray(32) { 1 }), fingerprintOf(ports))

            val prepared = runBlocking { ports.appPrepare(id, request) }

            assertEquals(
                "This Solana request could not be reviewed. Nothing was signed.",
                assertIs<AppPrepared.Refused>(prepared).reason,
            )
        } finally {
            session.close()
        }
    }

    /**
     * A Solana message of a version Lensly does not read: the review answers with the sentence of the closed list, which names no version
     * (#2021). The parser refuses it first; the review reads the request the refusal carries.
     */
    @Test
    fun aSolanaMessageOfAnUnreadVersionIsRefusedWithAMemberOfTheClosedList() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val cbor = SolanaRequestFixtures.requestCbor(byteArrayOf(0xFF.toByte()), fingerprintOf(ports), listOf(44L to true, 501L to true, 0L to true), REQUEST_ID, null)
            val request = assertNotNull(assertIs<ParseOutcome.Refused>(SolanaRequestParser.parse(SolSignRequest.UR_TYPE, cbor, ParserLimits())).request)

            val reason = assertIs<AppPrepared.Refused>(runBlocking { ports.appPrepare(id, request) }).reason

            assertEquals("This Solana message has a version Lensly does not read.", reason)
            assertTrue(reason in SolanaRefusals.LIST, reason)
        } finally {
            session.close()
        }
    }

    /**
     * A valid Solana request whose reading runs past the time budget at review is refused with the time sentence, not the fallback, which would
     * call valid data invalid (#2021).
     */
    @Test
    fun aSolanaRequestWhoseReadingRunsOutOfTimeIsRefusedWithTheTimeSentence() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val request = solanaRequest(legacyTransfer(SolanaAccount.publicKey(seed(), 0)), fingerprintOf(ports))

            val reason = assertIs<AppPrepared.Refused>(withMovingClock { runBlocking { ports.appPrepare(id, request) } }).reason

            assertEquals(DECODE_TIME_UP, reason)
            assertTrue(reason in SolanaRefusals.LIST, reason)
        } finally {
            session.close()
        }
    }

    /**
     * A valid Algorand request whose reading runs past the time budget at review is refused with the time sentence, not the fallback, which would
     * call valid data invalid (#2021).
     */
    @Test
    fun anAlgorandRequestWhoseReadingRunsOutOfTimeIsRefusedWithTheTimeSentence() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val request = algorandRequest(fingerprintOf(ports))

            val reason = assertIs<AppPrepared.Refused>(withMovingClock { runBlocking { ports.appPrepare(id, request) } }).reason

            assertEquals(DECODE_TIME_UP, reason)
            assertTrue(reason in AlgorandRefusals.LIST, reason)
        } finally {
            session.close()
        }
    }

    /** Runs [block] with the decode clock moving 2 s at each read, so every decode runs past its time budget, then gives the clock back. */
    private fun <T> withMovingClock(block: () -> T): T {
        val saved = DecodeClock.nanoTime
        var t = 0L
        DecodeClock.nanoTime = { t += 2_000_000_000L; t }
        try {
            return block()
        } finally {
            DecodeClock.nanoTime = saved
        }
    }

    /** A Solana request that names no requestId is refused, since its response must echo one. */
    @Test
    fun aSolanaRequestWithoutARequestIdIsRefused() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val request = solanaRequest(legacyTransfer(SolanaAccount.publicKey(seed(), 0)), fingerprintOf(ports), requestId = null)

            val prepared = runBlocking { ports.appPrepare(id, request) }

            assertEquals("Request has no ID", assertIs<AppPrepared.Refused>(prepared).reason)
        } finally {
            session.close()
        }
    }

    /** A Solana request that names another wallet's fingerprint is refused at the gate, before the request check. */
    @Test
    fun aSolanaRequestForAnotherWalletIsRefused() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val request = solanaRequest(legacyTransfer(ByteArray(32) { 1 }), fingerprintOf(ports) xor 1)

            val prepared = runBlocking { ports.appPrepare(id, request) }

            assertEquals("This request is for a different wallet", assertIs<AppPrepared.Refused>(prepared).reason)
        } finally {
            session.close()
        }
    }

    /** An Algorand request that names another wallet's fingerprint is refused at the gate, before the request check, as a Solana request is. */
    @Test
    fun anAlgorandRequestForAnotherWalletIsRefused() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            assertNotEquals(SignFlowAlgorandTest.FINGERPRINT, fingerprintOf(ports))
            val cbor = SignFlowAlgorandTest.requestCbor(SignFlowAlgorandTest.PAY_BASIC)
            val request = assertIs<ParseOutcome.Parsed>(AlgorandRequestParser.parse(AlgoSignRequest.UR_TYPE, cbor, ParserLimits())).request

            val prepared = runBlocking { ports.appPrepare(id, request) }

            assertEquals("This request is for a different wallet", assertIs<AppPrepared.Refused>(prepared).reason)
        } finally {
            session.close()
        }
    }

    /**
     * The sol-signature of the reviewed account verifies with the key the wallet stores for that account, and with no other. The app checks the
     * stored key before it signs, so the key that signs is the one the wallet holds.
     */
    @Test
    fun aSolanaSignatureVerifiesWithTheStoredKeyOfTheReviewedAccount() {
        val (session, id) = sessionWithWallet()
        try {
            val store = WalletStore(session)
            store.addSolanaAccounts(id, 2, BulkCap.DEFAULT.accounts)
            val ports = VaultSignPorts(context, holderOf(session))
            val message = legacyTransfer(SolanaAccount.publicKey(seed(), 1))
            val ready = reviewed(ports, id, solanaRequest(message, fingerprintOf(ports), index = 1L))
            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

            val signature = signatureOf(runBlocking { ports.appSign(ready, approval) })

            assertTrue(Ed25519Signer.verify(store.solanaKeys(id)[1], message, signature))
            assertFalse(Ed25519Signer.verify(store.solanaKeys(id)[0], message, signature))
        } finally {
            session.close()
        }
    }

    /** A reviewed account that the wallet holds no key for is refused, and nothing is signed. */
    @Test
    fun aSolanaSignatureForAnAccountTheWalletDoesNotHaveIsRefused() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addSolanaAccounts(id, 1, BulkCap.DEFAULT.accounts)
            val ports = VaultSignPorts(context, holderOf(session))
            val ready = reviewed(ports, id, solanaRequest(legacyTransfer(SolanaAccount.publicKey(seed(), 0)), fingerprintOf(ports)))
            // The owner approved the request for account 5, which the wallet holds no key for, so the key access is what refuses it.
            val outside = ready.copy(accountIndex = 5)
            val approval = assertNotNull(Approval.of(outside.review, outside.review.checkLabels().toSet(), outside.walletId, outside.accountIndex, outside.request.canonicalBytes()))

            assertFailsWith<IllegalArgumentException> {
                runBlocking { ports.appSign(outside, approval) }
            }
        } finally {
            session.close()
        }
    }

    /**
     * A request that carries its cancel (#2806) is reviewed as one hold that signs both, and its one approval signs the send and the cancel with the
     * account's key, in one answer. The same send without a cancel is reviewed as one request.
     */
    @Test
    fun anEvmRequestWithItsCancelIsSignedWithItByOneApproval() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val send = transfer(MONAD)
            val alone = reviewed(ports, id, evmRequest(send, MONAD, fingerprint = fingerprintOf(ports)))
            val cancel = TransactionEncoder.encode(
                RawTransaction.createTransaction(BigInteger.valueOf(3), BigInteger.valueOf(22_000_000_000L), BigInteger.valueOf(21_000), alone.signer.address, BigInteger.ZERO, "0x"),
                MONAD,
            )
            val ready = reviewed(ports, id, evmRequest(send, MONAD, fingerprint = fingerprintOf(ports), cancel = cancel))

            val frames = runBlocking { ports.appSign(ready, approvalOf(ready)) }

            assertFalse(alone.signsCancel)
            assertTrue(ready.signsCancel)
            val account = EvmFixtures.normalize(HdWallet(seed()).address(0))
            assertEquals(account, recoveredSignerOf(frames, send))
            assertEquals(account, recoveredSignerOf(frames, cancel, key = 4L))
        } finally {
            session.close()
        }
    }

    /**
     * An approval names the wallet and the account that sign the request, as well as the request (#656). The same request of another wallet, or of
     * another account, is refused before any key is opened.
     */
    @Test
    fun anApprovalRefusesTheSameRequestOfAnotherWalletOrAccount() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val ready = reviewed(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprintOf(ports)))
            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

            val otherWallet = assertFailsWith<IllegalArgumentException> {
                runBlocking { ports.appSign(ready.copy(walletId = "another wallet"), approval) }
            }
            val otherAccount = assertFailsWith<IllegalArgumentException> {
                runBlocking { ports.appSign(ready.copy(accountIndex = (ready.accountIndex ?: -1) + 1), approval) }
            }

            assertEquals("This request changed after you approved it. Nothing was signed.", otherWallet.message)
            assertEquals("This request changed after you approved it. Nothing was signed.", otherAccount.message)
        } finally {
            session.close()
        }
    }

    /**
     * An Algorand request that names another wallet is refused when it is signed, with the reason appPrepare gives, even when it comes in a
     * [AppPrepared.Ready] of this wallet with an approval made for exactly that request, wallet and account (#2192).
     */
    @Test
    fun aRequestThePrepareCheckRefusesIsNotSignedEvenWithItsApprovalForAlgorand() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addAlgorandAccounts(id, 1, BulkCap.DEFAULT.accounts)
            val ports = VaultSignPorts(context, holderOf(session))
            val ready = reviewed(ports, id, algorandRequest(fingerprintOf(ports)))

            assertNotSignedWithItsApproval(ports, session, ready, algorandRequest(fingerprintOf(ports) xor 1))
        } finally {
            session.close()
        }
    }

    /** The same as [aRequestThePrepareCheckRefusesIsNotSignedEvenWithItsApprovalForAlgorand], for a Solana request that names another wallet. */
    @Test
    fun aRequestThePrepareCheckRefusesIsNotSignedEvenWithItsApprovalForSolana() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addSolanaAccounts(id, 1, BulkCap.DEFAULT.accounts)
            val ports = VaultSignPorts(context, holderOf(session))
            val message = legacyTransfer(SolanaAccount.publicKey(seed(), 0))
            val ready = reviewed(ports, id, solanaRequest(message, fingerprintOf(ports)))

            assertNotSignedWithItsApproval(ports, session, ready, solanaRequest(message, fingerprintOf(ports) xor 1))
        } finally {
            session.close()
        }
    }

    /**
     * The same as [aRequestThePrepareCheckRefusesIsNotSignedEvenWithItsApprovalForAlgorand], for a Bitcoin request that claims inputs of two vault
     * wallets, which appPrepare refuses as several accounts.
     */
    @Test
    fun aRequestThePrepareCheckRefusesIsNotSignedEvenWithItsApprovalForBitcoin() {
        val (session, id) = sessionWithWallet()
        try {
            val store = WalletStore(session)
            val other = store.create(name = "OTHER", deviceGenerated = false, words = words, passphrase = otherPassphrase, nowMs = 2L)
            store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            store.addBitcoinAccounts(other, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val ours = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val theirs = BtcAccount.fromSeed(Mnemonic.of(words).use { it.deriveSeed(otherPassphrase) }, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val ports = VaultSignPorts(context, holderOf(session))
            val ready = reviewed(ports, id, bitcoinRequest(paidPsbt(ours), ours.masterFingerprint.toInt()))
            val spends = listOf(
                BtcFixtures.Spend(BtcFixtures.funding(ours, 0, 0, 100_000L), ours, 0, 0),
                BtcFixtures.Spend(BtcFixtures.funding(theirs, 0, 0, 100_000L), theirs, 0, 0),
            )
            val psbt = BtcFixtures.psbt(spends, BtcFixtures.paying(ours, paid = 30_000L, change = 150_000L))
            val refused = bitcoinRequest(psbt, ours.masterFingerprint.toInt(), theirs.masterFingerprint.toInt())

            assertNotSignedWithItsApproval(ports, session, ready, refused)
        } finally {
            session.close()
        }
    }

    /** The same as [aRequestThePrepareCheckRefusesIsNotSignedEvenWithItsApprovalForAlgorand], for an Ethereum request that names another wallet. */
    @Test
    fun aRequestThePrepareCheckRefusesIsNotSignedEvenWithItsApprovalForEthereum() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val ready = reviewed(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprintOf(ports)))

            assertNotSignedWithItsApproval(ports, session, ready, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprintOf(ports) xor 1))
        } finally {
            session.close()
        }
    }

    /**
     * A [AppPrepared.Ready] whose request prepares again as ready, but for another account or signer than the one it holds, is refused as a changed
     * request, even with an approval made for that account, and no key is opened (#2192).
     */
    @Test
    fun aReadyThatNamesAnotherAccountThanItsRequestIsNotSigned() {
        val (session, id) = sessionWithTwoAccounts()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val ready = reviewed(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprintOf(ports)))
            val accountOne = reviewed(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprintOf(ports), account = 1L))
            val otherAccount = ready.copy(accountIndex = accountOne.accountIndex)
            val otherSigner = ready.copy(signer = accountOne.signer)
            val approvals = listOf(otherAccount, otherSigner).map {
                assertNotNull(Approval.of(it.review, it.review.checkLabels().toSet(), it.walletId, it.accountIndex, it.request.canonicalBytes()))
            }
            assertNotEquals(ready.accountIndex, otherAccount.accountIndex)
            assertNotEquals(ready.signer, otherSigner.signer)
            withoutSecret(session, id)

            val refusals = listOf(otherAccount, otherSigner).zip(approvals).map { (forged, approval) ->
                assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(forged, approval) } }.message
            }

            assertEquals(List(2) { "This request changed after you approved it. Nothing was signed." }, refusals)
        } finally {
            session.close()
        }
    }

    /**
     * Asserts that [ports] does not sign [refused], a request that appPrepare refuses for the wallet of [ready], when it comes as [ready] with
     * [refused] in it and an approval made for exactly that request, wallet and account. The refusal is the reason appPrepare gives. The wallet's
     * secret is removed first, so a key opened before the refusal would fail on the missing secret with another message: no key is opened, and
     * nothing is signed.
     */
    private fun assertNotSignedWithItsApproval(ports: VaultSignPorts, session: VaultSession, ready: AppPrepared.Ready, refused: AppRequest) {
        val reason = assertIs<AppPrepared.Refused>(runBlocking { ports.appPrepare(ready.walletId, refused) }).reason
        val forged = ready.copy(request = refused)
        val approval = assertNotNull(Approval.of(forged.review, forged.review.checkLabels().toSet(), forged.walletId, forged.accountIndex, forged.request.canonicalBytes()))
        withoutSecret(session, forged.walletId)

        val thrown = assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(forged, approval) } }

        assertEquals(reason, thrown.message)
    }

    /**
     * Erases the secret of wallet [id], so any key opened for it fails. The erased file is still there, so it reads as an unreadable secret, not as
     * a wallet without one (#3023). The review reads only public keys, so it still runs.
     */
    private fun withoutSecret(session: VaultSession, id: String) {
        session.deleteRecord(id, WalletRecords.SECRET)
        assertFailsWith<UnreadableSecret> { WalletStore(session).secret(id) }
    }

    /** The sign prompt takes the App Password of the real vault, and refuses its Duress Password, which opens only the decoy. */
    @Test
    fun theSignPromptInTheRealVaultRejectsTheDuressPassword() {
        val gate = openedHolder(duressVault(), APP)
        val ports = VaultSignPorts(context, gate)

        assertEquals(PasswordCheck.Accepted, runBlocking { ports.checkPassword(APP.toCharArray()) })
        assertEquals(PasswordCheck.Rejected, runBlocking { ports.checkPassword(DURESS.toCharArray()) })
        assertNotNull(gate.openSession(), "the real session stays open")
    }

    /** The sign prompt in a decoy takes the Duress Password, and refuses the real App Password. */
    @Test
    fun theSignPromptInTheDecoyRejectsTheRealAppPassword() {
        val gate = openedHolder(duressVault(), DURESS)
        val ports = VaultSignPorts(context, gate)

        assertEquals(PasswordCheck.Accepted, runBlocking { ports.checkPassword(DURESS.toCharArray()) })
        assertEquals(PasswordCheck.Rejected, runBlocking { ports.checkPassword(APP.toCharArray()) })
        assertNotNull(gate.openSession(), "the decoy session stays open")
    }

    /** A real vault with a Duress Password. The App Password opens the real vault, and the Duress Password its decoy. */
    private fun duressVault(): Vault {
        val vault = Vault(VaultLayout(File(tmp.root, "duress")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
            val real = (vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session
            assertEquals(DuressResult.Enabled, vault.setDuress(real, DURESS.toCharArray(), DecoyVault::populate) { DecoyVault.fillRecords(it, AppSettings()) })
            real.close()
        }
        return vault
    }

    /** A gate with the session that [password] opens in [vault] adopted, as the gate leaves it. */
    private fun openedHolder(vault: Vault, password: String): VaultGate {
        val session = runBlocking { (vault.unlock(password.toCharArray()) as UnlockResult.Unlocked).session }
        val gate = testVaultGate(vault)
        gate.adopt(session, gate.unlockEpoch())
        return gate
    }

    /** A Bitcoin request is reviewed and signed through the ports, and the frames are the signer's own for the reviewed account. */
    @Test
    fun aBitcoinSignatureThroughThePortsIsTheSignersOwnForTheReviewedAccount() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val ports = VaultSignPorts(context, holderOf(session))
            val account = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
            val psbt = BtcFixtures.psbt(listOf(spend), BtcFixtures.paying(account, paid = 30_000L, change = 60_000L))
            val ready = reviewed(ports, id, bitcoinRequest(psbt, account.masterFingerprint.toInt()))
            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

            assertEquals(expectedFrames(ready.request, approval), runBlocking { ports.appSign(ready, approval) })
        } finally {
            session.close()
        }
    }

    /**
     * The algo-signature of an approved Algorand request verifies over "TX" and the transaction the request carries, with the key the wallet stores
     * for the reviewed account, and with no other key of the wallet.
     */
    @Test
    fun anAlgorandSignatureVerifiesOverTheSignedBytesWithTheStoredKeyOfTheReviewedAccount() {
        val (session, id) = sessionWithWallet()
        try {
            val store = WalletStore(session)
            store.addAlgorandAccounts(id, 2, BulkCap.DEFAULT.accounts)
            val ports = VaultSignPorts(context, holderOf(session))
            val ready = reviewed(ports, id, algorandRequest(fingerprintOf(ports)))
            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

            val answer = SignFlowAlgorandTest.algorandSignatureOf(runBlocking { ports.appSign(ready, approval) })

            val signed = bytesToSign(SignFlowAlgorandTest.SIGN_DATA)
            assertTrue(Ed25519Signer.verify(store.algorandKeys(id)[0], signed, answer.signature))
            assertFalse(Ed25519Signer.verify(store.algorandKeys(id)[1], signed, answer.signature))
        } finally {
            session.close()
        }
    }

    /** A request under the registry's `psbt` name is answered under that name, with the signer's own frames. */
    @Test
    fun aPsbtRequestIsAnsweredUnderThePsbtName() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val ports = VaultSignPorts(context, holderOf(session))
            val account = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
            val psbt = BtcFixtures.psbt(listOf(spend), BtcFixtures.paying(account, paid = 30_000L, change = 60_000L))
            val ready = reviewed(ports, id, bitcoinRequest(psbt, account.masterFingerprint.toInt(), urType = "psbt"))
            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

            val frames = runBlocking { ports.appSign(ready, approval) }

            assertEquals(expectedFrames(ready.request, approval), frames)
            assertTrue(frames.all { it.startsWith("ur:psbt/", ignoreCase = true) }, frames.first())
        } finally {
            session.close()
        }
    }

    /**
     * A request that also claims an input of a key outside the vault, whose derivation names that key's own fingerprint (a payjoin or another
     * party's input, #1954), names the routed wallet's account alone: it is reviewed with the outside-inputs warning, not refused as several
     * accounts, and only the input of this wallet is signed.
     */
    @Test
    fun aBitcoinRequestWithAnOutsideInputSignsOnlyTheAccountOfTheRoutedWallet() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val ours = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val outside = BtcAccount.fromSeed(ByteArray(16) { 9 }, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val spends = listOf(
                BtcFixtures.Spend(BtcFixtures.funding(ours, 0, 0, 100_000L), ours, 0, 0),
                BtcFixtures.Spend(BtcFixtures.funding(outside, 0, 0, 50_000L), outside, 0, 0),
            )
            val ports = VaultSignPorts(context, holderOf(session))
            val psbt = BtcFixtures.psbt(spends, BtcFixtures.paying(ours, paid = 30_000L, change = 110_000L))
            val fingerprints = listOf(ours.masterFingerprint.toInt(), outside.masterFingerprint.toInt())
            val ready = reviewed(ports, id, bitcoinRequest(psbt, *fingerprints.toIntArray()))
            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

            assertEquals(listOf(fingerprintOf(ports)), ready.request.header.signers.map { it.fingerprint })
            assertTrue("bitcoin.external-inputs" in ready.review.warnings.map { it.code }, ready.review.warnings.toString())
            assertEquals(expectedFrames(ready.request, approval), runBlocking { ports.appSign(ready, approval) })
            val response = BitcoinSigner().sign(BitcoinSigner().decode(ready.request), approval, WalletKeyAccess(seed()))
            val signed = BtcPsbt.parse(assertIs<Cbor.Bytes>(Cbor.decode(response.cbor)).value)
            assertTrue(signed.inputs[0].partialSigs.isNotEmpty(), "the input of this wallet must be signed")
            assertTrue(signed.inputs[1].partialSigs.isEmpty(), "the foreign input must stay unsigned")
        } finally {
            session.close()
        }
    }

    /**
     * A testnet4 request whose first path is another cosigner's, on mainnet's coin type, and whose later input names this wallet's account, is
     * reviewed and signed on testnet4: the header names the chain of the routed wallet's account path, not the chain the parser read first (#1953).
     */
    @Test
    fun aRequestWhoseFirstPathIsAnotherCosignersIsOnTheNetworkOfTheRoutedWallet() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val ours = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val cosigner = BtcAccount.fromSeed(ByteArray(16) { 9 }, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, 0)
            val spends = listOf(
                BtcFixtures.Spend(BtcFixtures.funding(cosigner, 0, 0, 50_000L), cosigner, 0, 0),
                BtcFixtures.Spend(BtcFixtures.funding(ours, 0, 0, 100_000L, salt = 2), ours, 0, 0),
            )
            val ports = VaultSignPorts(context, holderOf(session))
            val psbt = BtcFixtures.psbt(spends, BtcFixtures.paying(ours, paid = 30_000L, change = 110_000L))
            val parsed = bitcoinRequestNaming(psbt, BITCOIN_MAINNET, listOf(accountRefOf(cosigner), accountRefOf(ours)))
            val ready = reviewed(ports, id, parsed)
            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

            assertEquals(BITCOIN_TESTNET4, ready.request.header.chain)
            assertEquals(BITCOIN_TESTNET4, ready.review.chain)
            assertEquals(expectedFrames(ready.request, approval), runBlocking { ports.appSign(ready, approval) })
        } finally {
            session.close()
        }
    }

    /** A mainnet request whose first path is a cosigner's on testnet4 stays on mainnet, the network of the routed wallet's account path (#1953). */
    @Test
    fun aForeignTestnetPathDoesNotMoveAMainnetRequest() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, BulkCap.DEFAULT.accounts)
            val ours = BtcAccount.fromSeed(seed(), BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, 0)
            val cosigner = BtcAccount.fromSeed(ByteArray(16) { 9 }, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val spends = listOf(
                BtcFixtures.Spend(BtcFixtures.funding(cosigner, 0, 0, 50_000L), cosigner, 0, 0),
                BtcFixtures.Spend(BtcFixtures.funding(ours, 0, 0, 100_000L, salt = 2), ours, 0, 0),
            )
            val ports = VaultSignPorts(context, holderOf(session))
            val psbt = BtcFixtures.psbt(spends, BtcFixtures.paying(ours, paid = 30_000L, change = 110_000L))
            val parsed = bitcoinRequestNaming(psbt, BITCOIN_TESTNET4, listOf(accountRefOf(cosigner), accountRefOf(ours)))
            val ready = reviewed(ports, id, parsed)
            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

            assertEquals(BITCOIN_MAINNET, ready.request.header.chain)
            assertEquals(BITCOIN_MAINNET, ready.review.chain)
            assertEquals(expectedFrames(ready.request, approval), runBlocking { ports.appSign(ready, approval) })
        } finally {
            session.close()
        }
    }

    /**
     * A request whose header names another chain than the network its account path names is still refused at sign time, even under an approval
     * of that chain, and nothing is signed: setting the chain from the account path takes nothing away from the signer's own check (#1953).
     */
    @Test
    fun theAccountChainCheckStillRefusesAMismatch() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val ports = VaultSignPorts(context, holderOf(session))
            val account = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
            val psbt = BtcFixtures.psbt(listOf(spend), BtcFixtures.paying(account, paid = 30_000L, change = 60_000L))
            val ready = reviewed(ports, id, bitcoinRequest(psbt, account.masterFingerprint.toInt()))
            val mismatched = ready.copy(
                request = ready.request.copy(header = ready.request.header.copy(chain = BITCOIN_MAINNET)),
                review = ready.review.copy(chain = BITCOIN_MAINNET),
            )
            val approval = assertNotNull(
                Approval.of(mismatched.review, mismatched.review.checkLabels().toSet(), mismatched.walletId, mismatched.accountIndex, mismatched.request.canonicalBytes()),
            )

            val refused = assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(mismatched, approval) } }

            // The review prepared again at sign time is not the approved one, so appSign stops before the signer's own chain check.
            assertEquals("What Lensly shows for this request changed after you approved it. Nothing was signed.", refused.message)
        } finally {
            session.close()
        }
    }

    /**
     * An input that spends from an Address Book address, and one that spends from the wallet's own receive address 5 that no output pays, name
     * their addresses as the outputs' are named: the Address Book name and the account name are in the notes the review carries, and the
     * addresses are counterparties, so they open the Address Book.
     */
    @Test
    fun aBitcoinInputsAddressesAreNamedAsTheOutputsAre() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val ours = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val outside = BtcAccount.fromSeed(ByteArray(16) { 9 }, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val bookAddress = outside.receiveAddress(0)
            val ownAddress = ours.receiveAddress(5)
            AddressBookStore(session).put(AddressBookEntry("entry-1", bookAddress, "Alice", null))
            val spends = listOf(
                BtcFixtures.Spend(BtcFixtures.funding(outside, 0, 0, 100_000L), outside, 0, 0),
                BtcFixtures.Spend(BtcFixtures.funding(ours, 0, 5, 50_000L, salt = 2), ours, 0, 5),
            )
            val ports = VaultSignPorts(context, holderOf(session))
            val psbt = BtcFixtures.psbt(spends, BtcFixtures.paying(ours, paid = 30_000L, change = 110_000L))
            val ready = reviewed(ports, id, bitcoinRequest(psbt, ours.masterFingerprint.toInt()))

            assertEquals("Alice", ready.addressNotes.notesOf(bookAddress)?.entry?.name)
            assertNotNull(ready.addressNotes.notesOf(ownAddress)?.internal)
            assertTrue(bookAddress in ready.counterparties, ready.counterparties.toString())
            assertTrue(ownAddress in ready.counterparties, ready.counterparties.toString())
            assertFalse(ready.addressBookUnread)
        } finally {
            session.close()
        }
    }

    /** A damaged Address Book still opens the Bitcoin review, which says it could not be read, so no lookalike check reads as done (#3533). */
    @Test
    fun aBitcoinReviewWithADamagedAddressBookSaysItCouldNotBeRead() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            session.putVaultRecord("address-book", byteArrayOf(9, 9, 9))
            val ours = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val spends = listOf(BtcFixtures.Spend(BtcFixtures.funding(ours, 0, 5, 50_000L, salt = 2), ours, 0, 5))
            val ports = VaultSignPorts(context, holderOf(session))
            val psbt = BtcFixtures.psbt(spends, BtcFixtures.paying(ours, paid = 30_000L, change = 19_000L))

            assertTrue(reviewed(ports, id, bitcoinRequest(psbt, ours.masterFingerprint.toInt())).addressBookUnread)
        } finally {
            session.close()
        }
    }

    /**
     * Only the Address Book's own read marks it unread (#3541). A vault that is locked, or whose session is closed, at the notes read is the
     * wallet's failure: the read throws [WalletUnavailable], which the sign flow refuses as "The wallet could not be read", and no review
     * blames the Address Book for it.
     */
    @Test
    fun aVaultUnreadableAtTheNotesReadIsTheWalletsFailureNotTheBooks() {
        val addresses = listOf("0x9858EfFD232B4033E47d90003D41EC34EcaEda95")
        val lockedVault = Vault(VaultLayout(File(tmp.root, "locked")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        val locked = VaultSignPorts(context, testVaultGate(lockedVault))
        assertFailsWith<WalletUnavailable> { locked.addressNotesFor("any", addresses, EVM_FAMILY) }

        val (session, id) = sessionWithWallet()
        val ports = VaultSignPorts(context, holderOf(session))
        session.close()
        assertFailsWith<WalletUnavailable> { ports.addressNotesFor(id, addresses, EVM_FAMILY) }
    }

    /** Claimed inputs of two vault wallets are one request that no single signature covers, so it is refused as several accounts, for either wallet. */
    @Test
    fun aBitcoinRequestClaimingInputsOfTwoVaultWalletsIsRefusedAsSeveralAccounts() {
        val (session, id) = sessionWithWallet()
        try {
            val store = WalletStore(session)
            val other = store.create(name = "OTHER", deviceGenerated = false, words = words, passphrase = otherPassphrase, nowMs = 2L)
            store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            store.addBitcoinAccounts(other, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val ours = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val theirs = BtcAccount.fromSeed(Mnemonic.of(words).use { it.deriveSeed(otherPassphrase) }, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val spends = listOf(
                BtcFixtures.Spend(BtcFixtures.funding(ours, 0, 0, 100_000L), ours, 0, 0),
                BtcFixtures.Spend(BtcFixtures.funding(theirs, 0, 0, 100_000L), theirs, 0, 0),
            )
            val psbt = BtcFixtures.psbt(spends, BtcFixtures.paying(ours, paid = 30_000L, change = 150_000L))
            val request = bitcoinRequest(psbt, ours.masterFingerprint.toInt(), theirs.masterFingerprint.toInt())
            val ports = VaultSignPorts(context, holderOf(session))

            assertEquals(BtcRefusal.SeveralAccounts.reason, assertIs<AppPrepared.Refused>(runBlocking { ports.appPrepare(id, request) }).reason)
            assertEquals(BtcRefusal.SeveralAccounts.reason, assertIs<AppPrepared.Refused>(runBlocking { ports.appPrepare(other, request) }).reason)
        } finally {
            session.close()
        }
    }

    /**
     * A Bitcoin request refused for the key path an input names shows the reason for that input, and not that the wallet could not be read
     * (#2195). Branch 2 holds no address of the account.
     */
    @Test
    fun aBitcoinKeyPathRefusalShowsItsReason() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val account = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
            val psbt = BtcFixtures.psbt(listOf(spend), BtcFixtures.paying(account, paid = 30_000L, change = 60_000L))
                .withDerivation(0, KeyPathWithMaster(account.masterFingerprint, account.path.derive(2L).derive(0L)))
            val ports = VaultSignPorts(context, holderOf(session))

            val prepared = runBlocking { ports.appPrepare(id, bitcoinRequest(psbt, account.masterFingerprint.toInt())) }

            assertEquals(BtcRefusal.InputOutsideAccount(0).reason, assertIs<AppPrepared.Refused>(prepared).reason)
        } finally {
            session.close()
        }
    }

    /** The owner's Bitcoin settings decide the signature: a request reviewed under the default source policy is refused once Companion only is set. */
    @Test
    fun theOwnersBitcoinSourcePolicyDecidesTheSignature() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val account = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
            val ports = VaultSignPorts(context, holderOf(session))
            val psbt = BtcFixtures.psbt(listOf(spend), BtcFixtures.paying(account, paid = 30_000L, change = 60_000L))
            val ready = reviewed(ports, id, bitcoinRequest(psbt, account.masterFingerprint.toInt()))
            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))
            SettingsStore(session).save(AppSettings().withBitcoinSigningSource(SigningSourcePolicy.COMPANION_ONLY))

            val refused = assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(ready, approval) } }

            assertEquals(BtcRefusal.SourceExcluded.reason, refused.message)
        } finally {
            session.close()
        }
    }

    /**
     * The owner's saved fee limits are the limits of the Bitcoin review. A payment of 30,000 sat with a fee of 10,000 sat (a third of it, at
     * 71 sat/vB) has the fee-share warning alone under the default limits of 200 sat/vB and 10 per cent, and the fee-rate warning alone once
     * the saved limits are 1 sat/vB and 100 per cent.
     */
    @Test
    fun theOwnersSavedFeeLimitsDecideTheFeeWarningsOfTheBitcoinReview() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val ports = VaultSignPorts(context, holderOf(session))
            val account = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val request = bitcoinRequest(paidPsbt(account), account.masterFingerprint.toInt())
            fun feeWarnings(): List<String> = reviewed(ports, id, request).review.warnings.map { it.code }.filter { it.startsWith("bitcoin.high-fee") }

            assertEquals(listOf("bitcoin.high-fee-share"), feeWarnings())
            SettingsStore(session).save(AppSettings(bitcoinFeeThresholds = assertNotNull(BtcFeeThresholds.of(1, 100))))

            assertEquals(listOf("bitcoin.high-fee-rate"), feeWarnings())
        } finally {
            session.close()
        }
    }

    /**
     * A non-witness input that spends a segwit output is refused through the one sign flow, for each segwit Script Type, before any signature:
     * the legacy digest does not commit to the amount.
     */
    @Test
    fun aNonWitnessInputSpendingASegwitOutputIsRefusedThroughTheFlow() {
        val (session, id) = sessionWithWallet()
        try {
            val types = listOf(ScriptType.NATIVE_SEGWIT, ScriptType.NESTED_SEGWIT, ScriptType.TAPROOT)
            types.forEach { WalletStore(session).addBitcoinAccounts(id, it, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts) }
            val ports = VaultSignPorts(context, holderOf(session))
            val walletSeed = seed()
            for (type in types) {
                val account = BtcAccount.fromSeed(walletSeed, BtcNetwork.TESTNET4, type, 0)
                val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
                val psbt = BtcFixtures.previousTransactionOnly(spend, BtcFixtures.paying(account, paid = 90_000L, change = 0L).take(1))
                val flow = SignFlow(scanningAs(ports, bitcoinRequest(psbt, account.masterFingerprint.toInt())), id)

                runBlocking { flow.onScanned("crypto-psbt") }

                assertEquals(SignStep.Refused(BtcRefusal.SegwitWithoutWitness(0).reason), flow.state.value, type.name)
            }
        } finally {
            session.close()
        }
    }

    /**
     * A transaction that account 0 of a Mnemonic wallet sends is reviewed and signed through the one sign flow, with that account's key. The answer
     * is byte for byte the one the sign path gave before the flow moved to the chain app.
     */
    @Test
    fun anEthereumTransactionIsSignedWithTheKeyOfItsAccountAsBefore() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val signData = transfer(MONAD)
            val request = evmRequest(signData, MONAD, fingerprint = fingerprintOf(ports))

            assertEquals(expectedEvmFrames(signData, walletKey(0)), signedFrames(ports, id, request))
        } finally {
            session.close()
        }
    }

    /**
     * A Rabby account is the BIP44 address key of its index: m/44'/60'/0'/0/1 for index 1, below the two accounts of the test wallet. That key signs
     * the transaction, and the signature recovers to the address Rabby shows for it.
     */
    @Test
    fun aRabbyTransactionIsSignedWithTheBip44AddressKeyOfItsIndex() {
        val (session, id) = sessionWithTwoAccounts()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val signData = transfer(MONAD)
            val request = evmRequest(signData, MONAD, fingerprint = fingerprintOf(ports), bip44Index = 1)
            val frames = signedFrames(ports, id, request)

            assertEquals(expectedEvmFrames(signData, HdWallet(seed()).privateKey(0, 1)), frames)
            assertEquals(EvmFixtures.normalize(HdWallet(seed()).address(0, 1)), recoveredSignerOf(frames, signData))
            assertEquals("Address 1", reviewed(ports, id, request).signer.name)
        } finally {
            session.close()
        }
    }

    /**
     * The BIP44 address key of index 2 is past the wallet's two accounts: it is refused when it is prepared, and the key access refuses it when it is
     * signed.
     */
    @Test
    fun aRabbyIndexAtTheAccountCountIsRefusedWhenItIsPreparedAndWhenItIsSigned() {
        val (session, id) = sessionWithTwoAccounts()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val fingerprint = fingerprintOf(ports)
            val signData = transfer(MONAD)
            val refused = assertIs<AppPrepared.Refused>(
                runBlocking { ports.appPrepare(id, evmRequest(signData, MONAD, fingerprint = fingerprint, bip44Index = 2)) },
            )
            assertEquals("Unknown account", refused.reason)

            // An approved review of index 1 whose header names index 2 is refused by the key access, which holds no key past the account count.
            val ready = reviewed(ports, id, evmRequest(signData, MONAD, fingerprint = fingerprint, bip44Index = 1))
            val indexAtCount = listOf(
                PathStep(44, hardened = true),
                PathStep(60, hardened = true),
                PathStep(0, hardened = true),
                PathStep(0, hardened = false),
                PathStep(2, hardened = false),
            )
            val header = ready.request.header.copy(signers = listOf(SignerRef(fingerprint, indexAtCount)))
            val forged = ready.copy(request = ready.request.copy(header = header))
            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

            assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(forged, approval) } }
        } finally {
            session.close()
        }
    }

    /** Ledger Live's account 1 signs with its own key, m/44'/60'/1'/0/0, and the address it had before the BIP44 keys were signable. */
    @Test
    fun aLedgerLiveAccountOneIsSignedWithItsAddressAsBefore() {
        val (session, id) = sessionWithTwoAccounts()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val signData = transfer(MONAD)
            val frames = signedFrames(ports, id, evmRequest(signData, MONAD, fingerprint = fingerprintOf(ports), account = 1))

            assertEquals(expectedEvmFrames(signData, HdWallet(seed()).privateKey(1)), frames)
            assertEquals(EvmFixtures.normalize(HdWallet(seed()).address(1)), recoveredSignerOf(frames, signData))
        } finally {
            session.close()
        }
    }

    /**
     * A Single Key wallet holds one key. Its review does not read the path a request names, so the request is signed with that key as before, even
     * when the path names another account.
     */
    @Test
    fun aSingleKeyWalletSignsAnEthereumTransactionWithItsOnlyKey() {
        val key = walletKey(3)
        val session = openVaultSession(VaultLayout(tmp.root), ByteArray(32) { (it + 5).toByte() })
        try {
            val id = WalletStore(session).createSingleKey("KEY", key.copyOf(), nowMs = 1L)
            val ports = VaultSignPorts(context, holderOf(session))
            val signData = transfer(MONAD)
            val request = evmRequest(signData, MONAD, account = 5L, address = Numeric.hexStringToByteArray(AccountAddresses.addressOfPrivateKey(key)))

            assertEquals(expectedEvmFrames(signData, key), signedFrames(ports, id, request))
        } finally {
            session.close()
        }
    }

    /**
     * A Single Key wallet's review reads no private key: its address is the one its metadata stores. The key is read once, when the approved request
     * is signed (#2661).
     */
    @Test
    fun aSingleKeyWalletIsReviewedWithoutReadingItsKey() {
        val key = walletKey(3)
        val session = openVaultSession(VaultLayout(tmp.root), ByteArray(32) { (it + 5).toByte() })
        val reads = mutableListOf<String>()
        try {
            val id = WalletStore(session).createSingleKey("KEY", key.copyOf(), nowMs = 1L)
            secretReadSeam = { wallet -> synchronized(reads) { reads += wallet } }
            val ports = VaultSignPorts(context, holderOf(session))
            val request = evmRequest(transfer(MONAD), MONAD, address = Numeric.hexStringToByteArray(AccountAddresses.addressOfPrivateKey(key)))

            val ready = reviewed(ports, id, request)
            assertEquals(emptyList(), synchronized(reads) { reads.toList() }, "the review read a secret")

            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))
            runBlocking { ports.appSign(ready, approval) }
            assertEquals(listOf(id), synchronized(reads) { reads.toList() }, "signing reads the key once")
        } finally {
            secretReadSeam = null
            session.close()
        }
    }

    /** The review of a Mnemonic wallet's request reads the private key of no Single Key wallet the vault also holds (#2661). */
    @Test
    fun aReviewOfAnotherWalletReadsNoSingleKey() {
        val (session, id) = sessionWithWallet()
        val reads = mutableListOf<String>()
        try {
            val single = WalletStore(session).createSingleKey("KEY", walletKey(3), nowMs = 2L)
            val ports = VaultSignPorts(context, holderOf(session))
            val fingerprint = checkNotNull(runBlocking { ports.wallets() }.single { it.id == id }.masterFingerprint)
            secretReadSeam = { wallet -> synchronized(reads) { reads += wallet } }

            reviewed(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprint))

            assertFalse(single in synchronized(reads) { reads.toList() }, "the review read the Single Key's secret")
        } finally {
            secretReadSeam = null
            session.close()
        }
    }

    /**
     * A Single Key wallet whose stored public key is not its key's is reviewed with the address of the stored public key, and its signature is
     * refused as a sender mismatch: nothing is signed for an address the review did not show (#2661, #3142).
     */
    @Test
    fun aStoredAddressThatIsNotTheKeysSignsNothing() {
        val key = walletKey(3)
        val stored = AccountAddresses.addressOfPrivateKey(walletKey(4))
        val session = openVaultSession(VaultLayout(tmp.root), ByteArray(32) { (it + 5).toByte() })
        try {
            val store = WalletStore(session)
            val id = store.createSingleKey("KEY", key.copyOf(), nowMs = 1L)
            val damaged = assertNotNull(store.meta(id)).copy(singleKeyPublicKey = AccountAddresses.publicKeyOfPrivateKey(walletKey(4)))
            session.putRecord(id, WalletRecords.META, WalletRecords.encodeMeta(damaged))
            val ports = VaultSignPorts(context, holderOf(session))

            val ready = reviewed(ports, id, evmRequest(transfer(MONAD), MONAD, address = Numeric.hexStringToByteArray(stored)))
            val from = ready.review.sections.flatMap { it.rows }.single { it.label == "From" }
            assertEquals(stored.lowercase(), assertIs<DisplayValue.Address>(from.value).address.lowercase())

            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))
            val refused = assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(ready, approval) } }
            assertEquals("Key does not match account", refused.message)
        } finally {
            session.close()
        }
    }

    /** A transaction on a chain outside the manifest is reviewed with a warning, and signed as well, as the sign flow always signed such a request. */
    @Test
    fun aTransactionOnAChainOutsideTheManifestIsSignedToo() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val signData = transfer(POLYGON)
            val request = evmRequest(signData, POLYGON, fingerprint = fingerprintOf(ports))

            assertEquals(expectedEvmFrames(signData, walletKey(0)), signedFrames(ports, id, request))
        } finally {
            session.close()
        }
    }

    /**
     * A Hyperliquid L1 Agent message names chain 1337 in its domain, and an Arbitrum request asks to sign it. The review is built on the domain's chain,
     * so the approval names 1337, and the one sign flow signs the message under the account's key, as the message's own signature.
     */
    @Test
    fun aHyperliquidTypedMessageIsSignedOnItsDomainChainThroughTheOneSignFlow() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val ready = reviewed(ports, id, hyperliquidRequest(fingerprintOf(ports)))
            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

            assertEquals(ChainId("eip155:1337"), ready.review.chain)
            assertEquals(expectedTypedFrames(HYPERLIQUID_AGENT, walletKey(0)), runBlocking { ports.appSign(ready, approval) })
        } finally {
            session.close()
        }
    }

    /** An approval whose review names the request's chain, not the chain of the typed message's domain, is refused at sign time, and nothing is signed. */
    @Test
    fun aHyperliquidApprovalOfTheRequestsChainIsRefusedAtSignTime() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val ready = reviewed(ports, id, hyperliquidRequest(fingerprintOf(ports)))
            val tampered = ready.review.copy(chain = ChainId("eip155:$ARBITRUM"))
            val approval = assertNotNull(Approval.of(tampered, tampered.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

            val refused = assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(ready, approval) } }

            // The review prepared again at sign time is not the approved one, so appSign stops before the signer's own chain check.
            assertEquals("What Lensly shows for this request changed after you approved it. Nothing was signed.", refused.message)
        } finally {
            session.close()
        }
    }

    /**
     * A typed request whose body holds other typed data than its signData is refused when it is prepared, before any key is opened. The review would
     * show the body's data and the signature covers it, so the signData the request asks to sign must read to that same data (#1910).
     */
    @Test
    fun aTypedRequestWhoseBodyHoldsOtherTypedDataThanItsSignDataIsRefusedWhenItIsPrepared() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val signed = hyperliquidRequest(fingerprintOf(ports))
            reviewed(ports, id, signed)
            val other = assertIs<TypedDataParser.Result.Ok>(TypedDataParser.parse(OTHER_AGENT.toByteArray(Charsets.UTF_8)))
            val mismatched = AppRequest(signed.header, EvmRequestBody.encode(EvmRequestBody.decode(signed.body).copy(typed = other)))

            val refused = assertIs<AppPrepared.Refused>(runBlocking { ports.appPrepare(id, mismatched) })

            assertEquals("This request asks to sign different data from what it contains.", refused.reason)
            assertNotEquals(HASHES_MISMATCH, refused.reason)
            var recorded: ReviewRecord? = null
            val recording = VaultSignPorts(context, holderOf(session), writeRecord = { _, _, record -> recorded = record })
            runBlocking {
                recording.recordApp(
                    AppReviewEntry(id, ReviewOutcome.REFUSED, mismatched, reviewed = null, acknowledged = emptyList(), refusal = refused.reason),
                )
            }
            assertEquals("This request asks to sign different data from what it contains.", recorded?.refusal)
        } finally {
            session.close()
        }
    }

    /** A typed request whose signData does not read as typed data is refused when it is prepared, with the reason the parser gives for that signData. */
    @Test
    fun aTypedRequestWhoseSignDataDoesNotReadIsRefusedWithTheParsersReasonWhenItIsPrepared() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val signed = hyperliquidRequest(fingerprintOf(ports))
            val parsed = EvmRequestBody.decode(signed.body)
            val notTypedData = "not typed data".toByteArray(Charsets.UTF_8)
            val request = parsed.request
            val unreadable = EthSignRequest(
                request.requestId,
                notTypedData,
                request.dataType,
                request.chainId,
                request.derivationPath,
                request.sourceFingerprint,
                request.address,
                request.origin,
            )
            val reason = assertIs<TypedDataParser.Result.Rejected>(TypedDataParser.parse(notTypedData)).reason

            val refused = assertIs<AppPrepared.Refused>(
                runBlocking { ports.appPrepare(id, AppRequest(signed.header, EvmRequestBody.encode(parsed.copy(request = unreadable)))) },
            )

            assertEquals(reason, refused.reason)
        } finally {
            session.close()
        }
    }

    /**
     * A request whose header names a key outside the EVM scope is refused before any key is derived, since the owner approved the request without that
     * header (#656). The key access refuses such a key when the owner approves that very request: see the test after this one.
     */
    @Test
    fun aRequestForAKeyOutsideTheEvmScopeIsRefusedWhenItIsSigned() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val fingerprint = fingerprintOf(ports)
            val request = evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprint)
            val ready = reviewed(ports, id, request)
            // The review stays the one the owner saw. Only the path the header names changes, to m/44'/60'/0'/1/0: the EVM scope holds branch 0 only.
            val forged = ready.copy(request = withKeyOutsideTheEvmScope(request, fingerprint))
            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

            val refused = assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(forged, approval) } }

            assertEquals("This request changed after you approved it. Nothing was signed.", refused.message)
        } finally {
            session.close()
        }
    }

    /** A request whose header names a key outside the EVM scope is refused by the key access, once the owner has approved that very request (#656). */
    @Test
    fun aRequestForAKeyOutsideTheEvmScopeIsRefusedByTheKeyAccessWhenItWasApproved() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val fingerprint = fingerprintOf(ports)
            val ready = reviewed(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprint))
            val forged = ready.copy(request = withKeyOutsideTheEvmScope(ready.request, fingerprint))
            val approval = assertNotNull(Approval.of(forged.review, forged.review.checkLabels().toSet(), forged.walletId, forged.accountIndex, forged.request.canonicalBytes()))

            assertFailsWith<KeyScopeViolation> { runBlocking { ports.appSign(forged, approval) } }
        } finally {
            session.close()
        }
    }

    /** [request] with its header naming the key at branch 1 of account 0, which the EVM scope does not cover: the scope holds branch 0 only. */
    private fun withKeyOutsideTheEvmScope(request: AppRequest, fingerprint: Int): AppRequest {
        val outsidePath = listOf(PathStep(44, hardened = true), PathStep(60, hardened = true), PathStep(0, hardened = true), PathStep(1, hardened = false), PathStep(0, hardened = false))
        return request.copy(header = request.header.copy(signers = listOf(SignerRef(fingerprint, outsidePath))))
    }

    /**
     * An approval is for the request bytes it was given for (#656). The owner approves a transfer of one wei from the test wallet's account 0. A
     * transfer of two wei from the same account, on the same chain, is another request: it is refused when it is signed, and nothing is signed for
     * it. The approved transfer still signs with the key of its account.
     */
    @Test
    fun anApprovalSignsNoOtherRequestOfTheSameAccountAndChain() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val fingerprint = fingerprintOf(ports)
            val approved = reviewed(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprint))
            val other = reviewed(ports, id, evmRequest(transfer(MONAD, value = BigInteger.valueOf(2)), MONAD, fingerprint = fingerprint))
            val approval = assertNotNull(Approval.of(approved.review, approved.review.checkLabels().toSet(), approved.walletId, approved.accountIndex, approved.request.canonicalBytes()))

            val refused = assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(other, approval) } }

            assertEquals("This request changed after you approved it. Nothing was signed.", refused.message)
            assertEquals(expectedEvmFrames(transfer(MONAD), walletKey(0)), runBlocking { ports.appSign(approved, approval) })
        } finally {
            session.close()
        }
    }

    /**
     * The same as [anApprovalSignsNoOtherRequestOfTheSameAccountAndChain], for personal messages (#1949). The owner approves one message from the
     * test wallet's account 0. Another message from the same account, on the same chain, is refused when it is signed, and nothing is signed for it.
     * The EVM signer checks only the chain and the sender of a message, so only the approval tells the two apart. The approved message still signs.
     */
    @Test
    fun anApprovalOfOneMessageSignsNoOtherMessage() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val fingerprint = fingerprintOf(ports)
            val approved = reviewed(ports, id, personalMessage("Log in to example.org", fingerprint))
            val other = reviewed(ports, id, personalMessage("Send all funds to 0x9858", fingerprint))
            val approval = approvalOf(approved)

            val refused = assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(other, approval) } }

            assertEquals("This request changed after you approved it. Nothing was signed.", refused.message)
            assertTrue(runBlocking { ports.appSign(approved, approval) }.isNotEmpty())
        } finally {
            session.close()
        }
    }

    /**
     * An approval is for one kind of request (#1949). The approval of a transfer from account 0 signs no personal message from the same account on
     * the same chain, and the approval of such a message signs no transfer. Each is refused before any key is opened, and nothing is signed.
     */
    @Test
    fun anApprovalOfOneKindSignsNoRequestOfAnotherKind() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val fingerprint = fingerprintOf(ports)
            val transaction = reviewed(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprint))
            val message = reviewed(ports, id, personalMessage("Log in to example.org", fingerprint))

            val messageWithTransactionApproval = assertFailsWith<IllegalArgumentException> {
                runBlocking { ports.appSign(message, approvalOf(transaction)) }
            }
            val transactionWithMessageApproval = assertFailsWith<IllegalArgumentException> {
                runBlocking { ports.appSign(transaction, approvalOf(message)) }
            }

            assertEquals("This request changed after you approved it. Nothing was signed.", messageWithTransactionApproval.message)
            assertEquals("This request changed after you approved it. Nothing was signed.", transactionWithMessageApproval.message)
        } finally {
            session.close()
        }
    }

    /**
     * An approval is for the whole request, its header included (#656). The owner approves a transfer from account 0 of the test wallet. The same
     * transfer whose header names another master fingerprint is another request. The review does not show that fingerprint, and the EVM signer does
     * not read it, so only the approval refuses it: it is refused before any key is opened, and nothing is signed for it.
     */
    @Test
    fun anApprovalSignsNoOtherFingerprintOfTheSameRequest() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val fingerprint = fingerprintOf(ports)
            val approved = reviewed(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprint))
            val approval = assertNotNull(Approval.of(approved.review, approved.review.checkLabels().toSet(), approved.walletId, approved.accountIndex, approved.request.canonicalBytes()))
            val signer = approved.request.header.signers.single()
            val otherHeader = approved.request.header.copy(signers = listOf(signer.copy(fingerprint = fingerprint xor 1)))
            val other = approved.copy(request = approved.request.copy(header = otherHeader))

            val refused = assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(other, approval) } }

            assertEquals("This request changed after you approved it. Nothing was signed.", refused.message)
            assertEquals(expectedEvmFrames(transfer(MONAD), walletKey(0)), runBlocking { ports.appSign(approved, approval) })
        } finally {
            session.close()
        }
    }

    /** The same as [anApprovalSignsNoOtherFingerprintOfTheSameRequest], with the header's signer path changed to account 1 (#656). */
    @Test
    fun anApprovalSignsNoOtherSignerPathOfTheSameRequest() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val fingerprint = fingerprintOf(ports)
            val approved = reviewed(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprint))
            val approval = assertNotNull(Approval.of(approved.review, approved.review.checkLabels().toSet(), approved.walletId, approved.accountIndex, approved.request.canonicalBytes()))
            val accountOne = listOf(
                PathStep(44, hardened = true), PathStep(60, hardened = true), PathStep(1, hardened = true),
                PathStep(0, hardened = false), PathStep(0, hardened = false),
            )
            val signer = approved.request.header.signers.single()
            val otherHeader = approved.request.header.copy(signers = listOf(signer.copy(path = accountOne)))
            val other = approved.copy(request = approved.request.copy(header = otherHeader))

            val refused = assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(other, approval) } }

            assertEquals("This request changed after you approved it. Nothing was signed.", refused.message)
            assertEquals(expectedEvmFrames(transfer(MONAD), walletKey(0)), runBlocking { ports.appSign(approved, approval) })
        } finally {
            session.close()
        }
    }

    /**
     * The Bitcoin request of [psbt] that names an account of each fingerprint in [fingerprints], at account 0 of native segwit on testnet4: the
     * header the parser makes for those inputs, with the PSBT's own bytes as its body. The parser is not run here, since Robolectric cannot decode
     * the `crypto-psbt` CBOR (hummingbird needs a newer cbor than the Robolectric classpath has).
     */
    private val pairingCases = 200
    private val readyOutcome = "ready"
    private val unreadableOutcome = "unreadable"

    /**
     * P4 for a Lensly EVM sign request. The review reads only the wallet and the account the request names, so for every seed the request is refused
     * when it names another wallet's fingerprint, an account the wallet does not have, or no wallet; or it names a wallet that was removed; or the
     * vault holds no wallet at all. The wallets of the vault are the same afterwards.
     */
    @Test
    fun anEthereumRequestWithoutItsPairingIsRefusedForEverySeed() {
        val (session, id) = sessionWithWallet()
        val emptySession = emptySession()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val empty = VaultSignPorts(context, holderOf(emptySession))
            val fingerprint = fingerprintOf(ports)
            val gone = removedWalletOf(session)
            val walletsBefore = WalletStore(session).list().map { it.id }
            for (n in 0 until pairingCases) {
                val random = Random(n)
                val foreign = fingerprint xor (1 + random.nextInt(Int.MAX_VALUE - 1))
                val cases = listOf(
                    Triple(
                        "another wallet's fingerprint",
                        reviewOutcome(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = foreign)),
                        "This request is for a different wallet",
                    ),
                    Triple(
                        "an account the wallet does not have",
                        reviewOutcome(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprint, account = 1L + random.nextInt(50))),
                        "Unknown account",
                    ),
                    Triple(
                        "no wallet fingerprint",
                        reviewOutcome(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = null)),
                        "The request does not say which wallet it is for",
                    ),
                    Triple("a removed wallet", reviewOutcome(ports, gone, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprint)), unreadableOutcome),
                    Triple("a vault with no wallet", reviewOutcome(empty, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprint)), unreadableOutcome),
                )
                for ((case, outcome, expected) in cases) assertEquals(expected, outcome, "seed $n: $case")
            }
            assertEquals(walletsBefore, WalletStore(session).list().map { it.id }, "A refused request changed the vault.")
        } finally {
            session.close()
            emptySession.close()
        }
    }

    /** The EVM request of the wallet's own account, naming its own fingerprint, is reviewed, so the property above is not vacuous. */
    @Test
    fun anEthereumRequestWithItsPairingIsReviewedAsTheControl() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            reviewed(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprintOf(ports)))
        } finally {
            session.close()
        }
    }

    /**
     * P4 for a Lensly Solana sign request, as for the EVM request: for every seed a request that names another wallet's fingerprint, names no
     * fingerprint, names a removed wallet, or is read by a vault with no wallet is refused, and the vault keeps its wallets.
     */
    @Test
    fun aSolanaRequestWithoutItsPairingIsRefusedForEverySeed() {
        val (session, id) = sessionWithWallet()
        val emptySession = emptySession()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val empty = VaultSignPorts(context, holderOf(emptySession))
            val fingerprint = fingerprintOf(ports)
            val gone = removedWalletOf(session)
            val walletsBefore = WalletStore(session).list().map { it.id }
            val payer = SolanaAccount.publicKey(seed(), 0)
            for (n in 0 until pairingCases) {
                val foreign = fingerprint xor (1 + Random(n).nextInt(Int.MAX_VALUE - 1))
                val cases = listOf(
                    Triple(
                        "another wallet's fingerprint",
                        reviewOutcome(ports, id, solanaRequest(legacyTransfer(payer), foreign)),
                        "This request is for a different wallet",
                    ),
                    Triple(
                        "no wallet fingerprint",
                        reviewOutcome(ports, id, solanaRequestWithoutFingerprint(legacyTransfer(payer))),
                        "The request does not say which wallet it is for",
                    ),
                    Triple("a removed wallet", reviewOutcome(ports, gone, solanaRequest(legacyTransfer(payer), fingerprint)), unreadableOutcome),
                    Triple("a vault with no wallet", reviewOutcome(empty, id, solanaRequest(legacyTransfer(payer), fingerprint)), unreadableOutcome),
                )
                for ((case, outcome, expected) in cases) assertEquals(expected, outcome, "seed $n: $case")
            }
            assertEquals(walletsBefore, WalletStore(session).list().map { it.id }, "A refused request changed the vault.")
        } finally {
            session.close()
            emptySession.close()
        }
    }

    /** The Solana request of the wallet's own account, naming its own fingerprint, is reviewed, so the property above is not vacuous. */
    @Test
    fun aSolanaRequestWithItsPairingIsReviewedAsTheControl() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            reviewed(ports, id, solanaRequest(legacyTransfer(SolanaAccount.publicKey(seed(), 0)), fingerprintOf(ports)))
        } finally {
            session.close()
        }
    }

    /**
     * P4 for a Lensly Algorand sign request. The gate reads the wallet the request names before anything else about it, so for every seed a request
     * naming another wallet, no wallet, a removed wallet, or a vault with no wallet is refused, and the vault keeps its wallets.
     */
    @Test
    fun anAlgorandRequestWithoutItsPairingIsRefusedForEverySeed() {
        val (session, id) = sessionWithWallet()
        val emptySession = emptySession()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val empty = VaultSignPorts(context, holderOf(emptySession))
            val fingerprint = fingerprintOf(ports)
            val gone = removedWalletOf(session)
            val walletsBefore = WalletStore(session).list().map { it.id }
            for (n in 0 until pairingCases) {
                val foreign = fingerprint xor (1 + Random(n).nextInt(Int.MAX_VALUE - 1))
                val cases = listOf(
                    Triple("another wallet's fingerprint", reviewOutcome(ports, id, algorandRequest(foreign)), "This request is for a different wallet"),
                    Triple("no wallet fingerprint", reviewOutcome(ports, id, algorandRequest(null)), "The request does not say which wallet it is for"),
                    Triple("a removed wallet", reviewOutcome(ports, gone, algorandRequest(fingerprint)), unreadableOutcome),
                    Triple("a vault with no wallet", reviewOutcome(empty, id, algorandRequest(fingerprint)), unreadableOutcome),
                )
                for ((case, outcome, expected) in cases) assertEquals(expected, outcome, "seed $n: $case")
            }
            assertEquals(walletsBefore, WalletStore(session).list().map { it.id }, "A refused request changed the vault.")
        } finally {
            session.close()
            emptySession.close()
        }
    }

    /**
     * The Algorand request naming this wallet's fingerprint is reviewed Ready, as the EVM, Solana and Bitcoin controls are, so a gate that refuses
     * every Algorand request with another reason fails here.
     */
    @Test
    fun anAlgorandRequestWithItsPairingPassesTheWalletCheckAsTheControl() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            reviewed(ports, id, algorandRequest(fingerprintOf(ports)))
        } finally {
            session.close()
        }
    }

    /**
     * The Algorand request for this wallet's transaction, naming another wallet's fingerprint in place of this wallet's, is refused as a request for
     * another wallet. The wallet check in algorandPrepare decides it at the gate, before the request check, so this fails if that check is removed.
     */
    @Test
    fun anAlgorandRequestNamingAnotherWalletsFingerprintIsForAnotherWallet() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val prepared = runBlocking { ports.appPrepare(id, algorandRequest(fingerprintOf(ports) xor 1)) }
            assertEquals("This request is for a different wallet", assertIs<AppPrepared.Refused>(prepared).reason)
        } finally {
            session.close()
        }
    }

    /**
     * #2252, through the one sign flow with the real ports: a scan not tied to a wallet, of an Algorand request naming another wallet's fingerprint,
     * matches no wallet of the vault, so it is refused as matching none and not with the reason of a flow tied to one wallet.
     */
    @Test
    fun aScanNotTiedToAWalletOfARequestForAnotherWalletMatchesNoWallet() {
        val (session, _) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val flow = SignFlow(scanningAs(ports, algorandRequest(fingerprintOf(ports) xor 1)), walletId = null)

            runBlocking { flow.onScanned("algo-sign-request") }

            val refused = assertIs<SignStep.Refused>(flow.state.value)
            assertEquals("No wallet in this vault can sign this request", refused.reason)
            assertFalse("This request is for a different wallet" in refused.toString(), refused.toString())
        } finally {
            session.close()
        }
    }

    /**
     * #2252, through the one sign flow with the real ports: a flow tied to one wallet, given an Algorand request naming another wallet's fingerprint,
     * is refused as a request for a different wallet, and not as matching no wallet of the vault.
     */
    @Test
    fun aFlowTiedToOneWalletRefusesARequestForAnotherWalletAsForADifferentWallet() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val flow = SignFlow(scanningAs(ports, algorandRequest(fingerprintOf(ports) xor 1)), id)

            runBlocking { flow.onScanned("algo-sign-request") }

            val refused = assertIs<SignStep.Refused>(flow.state.value)
            assertEquals("This request is for a different wallet", refused.reason)
            assertFalse("No wallet in this vault can sign this request" in refused.toString(), refused.toString())
        } finally {
            session.close()
        }
    }

    /**
     * A Solana request for an account the wallet does not hold is refused even when the request check accepts it, because the island decides the account.
     * The check is replaced by one that skips the account and address rules, so only the island can refuse the request.
     */
    @Test
    fun aSolanaRequestForAnAccountTheWalletDoesNotHaveIsRefusedEvenWhenTheCheckAcceptsIt() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session), checkSolana = { r, keys, t, u, f ->
                val noAddress = SolSignRequest(r.requestId, r.signData, r.derivationPath, r.sourceFingerprint, null, r.origin, r.signType, r.cluster)
                SolanaRequestCheck.checkSigner(noAddress, SolanaRequestCheck.readSignData(noAddress), 0, keys[0], t, u, f)
            })
            assertTrue(WalletStore(session).solanaKeys(id).size <= 50)
            val payer = SolanaAccount.publicKey(seed(), 0)

            val prepared = runBlocking { ports.appPrepare(id, solanaRequest(legacyTransfer(payer), fingerprintOf(ports), index = 50L)) }

            assertEquals(SolanaRequestCheck.UNKNOWN_ACCOUNT, assertIs<AppPrepared.Refused>(prepared).reason)
        } finally {
            session.close()
        }
    }

    /**
     * A settings record that cannot be read signs only Bitcoin requests that carry Lumio's mark, so a saved Companion only is never silently lifted
     * to Any (#3542).
     */
    @Test
    fun aDamagedSettingsRecordRefusesABitcoinRequestWithoutLumiosMark() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val account = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
            val psbt = BtcFixtures.psbt(listOf(spend), BtcFixtures.paying(account, paid = 30_000L, change = 60_000L))
            SettingsStore(session).save(AppSettings().withBitcoinSigningSource(SigningSourcePolicy.COMPANION_ONLY))
            val file = session.vaultRecordFileForTesting("settings")
            val bytes = file.readBytes()
            bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
            file.writeBytes(bytes)

            val prepared = runBlocking { VaultSignPorts(context, holderOf(session)).appPrepare(id, bitcoinRequest(psbt, account.masterFingerprint.toInt())) }

            assertEquals(BtcRefusal.SourceExcluded.reason, assertIs<AppPrepared.Refused>(prepared).reason)
        } finally {
            session.close()
        }
    }

    /**
     * A settings record that cannot be read reaches the Solana check as Refuse, not as the default Warn, so a saved Refuse is never silently
     * lifted (#3542).
     */
    @Test
    fun aDamagedSettingsRecordReachesTheSolanaCheckAsRefuse() {
        val (session, id) = sessionWithWallet()
        try {
            SettingsStore(session).save(AppSettings(unknownCallPolicy = UnknownCallPolicy.REFUSE))
            val file = session.vaultRecordFileForTesting("settings")
            val bytes = file.readBytes()
            bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
            file.writeBytes(bytes)
            var seen: UnknownCallPolicy? = null
            val ports = VaultSignPorts(context, holderOf(session), checkSolana = { r, keys, t, u, f ->
                seen = u
                SolanaRequestCheck.check(r, keys, t, u, f)
            })
            val payer = SolanaAccount.publicKey(seed(), 0)

            runBlocking { ports.appPrepare(id, solanaRequest(legacyTransfer(payer), fingerprintOf(ports))) }

            assertEquals(UnknownCallPolicy.REFUSE, seen)
        } finally {
            session.close()
        }
    }

    /**
     * The Solana signer's own check applies the saved Unknown Contract Calls setting (#3546). The request check is replaced by one that always
     * reviews under Warn, as a prepare that skipped the setting would, so only the signer's own check stands between a saved Refuse and a
     * signature on a call to a program Lensly does not read. Under a saved Warn the same request is signed.
     */
    @Test
    fun aSavedRefuseIsAppliedByTheSolanaSignersOwnCheck() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addSolanaAccounts(id, 1, BulkCap.DEFAULT.accounts)
            val ports = VaultSignPorts(context, holderOf(session), checkSolana = { r, keys, t, _, f ->
                SolanaRequestCheck.check(r, keys, t, UnknownCallPolicy.WARN, f)
            })
            val payer = SolanaAccount.publicKey(seed(), 0)
            val program = ByteArray(32) { 0x42 }
            val call = SolanaRequestFixtures.Instruction(program, listOf(payer), byteArrayOf(1))
            val signData = SolanaRequestFixtures.message(listOf(payer), emptyList(), ByteArray(32) { 7 }, listOf(call), readonly = listOf(program))
            val ready = reviewed(ports, id, solanaRequest(signData, fingerprintOf(ports)))
            SettingsStore(session).save(AppSettings(unknownCallPolicy = UnknownCallPolicy.REFUSE))

            val refused = assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(ready, approvalOf(ready)) } }

            assertEquals(SolanaRequestCheck.UNKNOWN_PROGRAM_REFUSAL, refused.message)
            SettingsStore(session).save(AppSettings(unknownCallPolicy = UnknownCallPolicy.WARN))
            assertEquals(1, runBlocking { ports.appSign(ready, approvalOf(ready)) }.size)
        } finally {
            session.close()
        }
    }

    /**
     * A Solana request that names another address is refused even when the request check accepts it, because the island decides the address. The check
     * is replaced by one that skips the account and address rules, as in the test above.
     */
    @Test
    fun aSolanaRequestNamingAnotherAddressIsRefusedEvenWhenTheCheckAcceptsIt() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session), checkSolana = { r, keys, t, u, f ->
                val noAddress = SolSignRequest(r.requestId, r.signData, r.derivationPath, r.sourceFingerprint, null, r.origin, r.signType, r.cluster)
                SolanaRequestCheck.checkSigner(noAddress, SolanaRequestCheck.readSignData(noAddress), 0, keys[0], t, u, f)
            })
            val payer = SolanaAccount.publicKey(seed(), 0)
            val request = solanaRequest(legacyTransfer(payer), fingerprintOf(ports), address = ByteArray(32) { 7 })

            val prepared = runBlocking { ports.appPrepare(id, request) }

            assertEquals(SolanaRequestCheck.DIFFERENT_ADDRESS, assertIs<AppPrepared.Refused>(prepared).reason)
        } finally {
            session.close()
        }
    }

    /**
     * An Algorand request for an account the wallet does not hold is refused even when the request check accepts it, because the island decides the
     * account. The check is replaced by one that skips the account and address rules, so only the island can refuse the request.
     */
    @Test
    fun anAlgorandRequestForAnAccountTheWalletDoesNotHaveIsRefusedEvenWhenTheCheckAcceptsIt() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session), checkAlgorand = { r, keys, assets ->
                AlgorandRequestCheck.checkSigner(r.signData, 0, keys[0], r.requestId, assets, r.origin)
            })
            assertTrue(WalletStore(session).algorandKeys(id).size <= 50)

            val prepared = runBlocking { ports.appPrepare(id, algorandRequest(fingerprintOf(ports), account = 50L)) }

            assertEquals(AlgorandRequestCheck.UNKNOWN_ACCOUNT, assertIs<AppPrepared.Refused>(prepared).reason)
        } finally {
            session.close()
        }
    }

    /**
     * An Algorand request that names another address is refused even when the request check accepts it, because the island decides the address. The check
     * is replaced by one that skips the account and address rules, as in the test above.
     */
    @Test
    fun anAlgorandRequestNamingAnotherAddressIsRefusedEvenWhenTheCheckAcceptsIt() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session), checkAlgorand = { r, keys, assets ->
                AlgorandRequestCheck.checkSigner(r.signData, 0, keys[0], r.requestId, assets, r.origin)
            })
            val fingerprint = fingerprintOf(ports)
            for (address in listOf(AlgoAddress.encode(ByteArray(32) { 7 }), "NOT-AN-ADDRESS")) {
                val prepared = runBlocking { ports.appPrepare(id, algorandRequest(fingerprint, address = address)) }
                assertEquals(AlgorandRequestCheck.DIFFERENT_ADDRESS, assertIs<AppPrepared.Refused>(prepared).reason, address)
            }
        } finally {
            session.close()
        }
    }

    /** A request for another wallet that also names an account the wallet does not hold gives the wallet's reason, on both chains. */
    @Test
    fun aRequestForAnotherWalletAndAnUnknownAccountGivesTheWalletReason() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val foreign = fingerprintOf(ports) xor 1
            val payer = SolanaAccount.publicKey(seed(), 0)

            val solana = runBlocking { ports.appPrepare(id, solanaRequest(legacyTransfer(payer), foreign, index = 50L)) }
            val algorand = runBlocking { ports.appPrepare(id, algorandRequest(foreign, account = 50L)) }

            assertEquals("This request is for a different wallet", assertIs<AppPrepared.Refused>(solana).reason)
            assertEquals("This request is for a different wallet", assertIs<AppPrepared.Refused>(algorand).reason)
        } finally {
            session.close()
        }
    }

    /** The real check's words for an Algorand request that names another address: the island refuses the address, and the check's reason is shown. */
    @Test
    fun anAlgorandRequestNamingAnotherAddressKeepsItsWords() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val request = algorandRequest(fingerprintOf(ports), address = AlgoAddress.encode(ByteArray(32) { 7 }))

            val prepared = runBlocking { ports.appPrepare(id, request) }

            assertEquals(AlgorandRequestCheck.DIFFERENT_ADDRESS, assertIs<AppPrepared.Refused>(prepared).reason)
        } finally {
            session.close()
        }
    }

    /**
     * P4 for a Lensly Bitcoin sign request. The request's inputs are reviewed for the wallet only when they belong to it. For every seed the inputs of
     * another wallet are not reviewed for this one, whichever of its accounts they spend, and a removed wallet or a vault with no wallet is unreadable.
     */
    @Test
    fun aBitcoinRequestWithoutItsPairingIsRefusedForEverySeed() {
        val (session, id) = sessionWithWallet()
        val emptySession = emptySession()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val ports = VaultSignPorts(context, holderOf(session))
            val empty = VaultSignPorts(context, holderOf(emptySession))
            val gone = removedWalletOf(session)
            val account = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val own = bitcoinRequest(paidPsbt(account), account.masterFingerprint.toInt())
            val otherSeed = Mnemonic.of(List(23) { "zoo" } + "vote").use { it.deriveSeed("") }
            val walletsBefore = WalletStore(session).list().map { it.id }
            for (n in 0 until pairingCases) {
                val other = BtcAccount.fromSeed(otherSeed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, Random(n).nextInt(4))
                val foreign = bitcoinRequest(paidPsbt(other), other.masterFingerprint.toInt())
                assertEquals(BtcRefusal.NoStoredAccount.reason, reviewOutcome(ports, id, foreign), "seed $n: the inputs of another wallet were reviewed")
                assertEquals(unreadableOutcome, reviewOutcome(ports, gone, own), "seed $n: a removed wallet")
                assertEquals(unreadableOutcome, reviewOutcome(empty, id, own), "seed $n: a vault with no wallet")
            }
            assertEquals(walletsBefore, WalletStore(session).list().map { it.id }, "A refused request changed the vault.")
        } finally {
            session.close()
            emptySession.close()
        }
    }

    /** The Bitcoin request whose inputs belong to this wallet is reviewed, so the property above is not vacuous. */
    @Test
    fun aBitcoinRequestWithItsPairingIsReviewedAsTheControl() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val ports = VaultSignPorts(context, holderOf(session))
            val account = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            reviewed(ports, id, bitcoinRequest(paidPsbt(account), account.masterFingerprint.toInt()))
        } finally {
            session.close()
        }
    }

    /** The outcome of reviewing [request] against wallet [walletId] of [ports]: the reason it is refused, [readyOutcome], or [unreadableOutcome]. */
    private fun reviewOutcome(ports: VaultSignPorts, walletId: String, request: AppRequest): String = try {
        when (val prepared = runBlocking { ports.appPrepare(walletId, request) }) {
            is AppPrepared.Refused -> prepared.reason
            else -> readyOutcome
        }
    } catch (e: WalletUnavailable) {
        unreadableOutcome
    }

    /** A vault session holding no wallet. The caller closes it. */
    private fun emptySession(): VaultSession = openVaultSession(VaultLayout(tmp.newFolder()), ByteArray(32) { (it + 9).toByte() })

    /** Adds a wallet to [session] and removes it again, so the id it returns names a pairing that the vault no longer holds. */
    private fun removedWalletOf(session: VaultSession): String {
        val id = WalletStore(session).create(name = "GONE", deviceGenerated = false, words = words, passphrase = otherPassphrase, nowMs = 2L)
        WalletStore(session).delete(id)
        return id
    }

    /** The PSBT that spends the coin of [account] for a payment of 30,000 sat, with 60,000 sat back as change, as the wallet sends it. */
    private fun paidPsbt(account: BtcAccount): Psbt {
        val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
        return BtcFixtures.psbt(listOf(spend), BtcFixtures.paying(account, paid = 30_000L, change = 60_000L))
    }

    /** A Solana request for [signData] whose key path names no wallet fingerprint, as a wallet that leaves it out sends. */
    private fun solanaRequestWithoutFingerprint(signData: ByteArray): AppRequest {
        val components = listOf(44L to true, 501L to true, 0L to true).flatMap { (index, hardened) -> listOf(Cbor.Uint(index), Cbor.Bool(hardened)) }
        val fields = listOf(
            Cbor.Uint(1L) to Cbor.Tagged(37, Cbor.Bytes(SolanaRequestFixtures.REQUEST_ID)),
            Cbor.Uint(2L) to Cbor.Bytes(signData),
            Cbor.Uint(3L) to Cbor.Tagged(304, Cbor.Dict(listOf(Cbor.Uint(1L) to Cbor.Arr(components)))),
            Cbor.Uint(5L) to Cbor.Text("solflare"),
            Cbor.Uint(6L) to Cbor.Uint(1L),
        )
        val cbor = Cbor.encode(Cbor.Dict(fields))
        return assertIs<ParseOutcome.Parsed>(SolanaRequestParser.parse(SolSignRequest.UR_TYPE, cbor, ParserLimits())).request
    }

    /**
     * An Algorand request for the transaction of [SignFlowAlgorandTest.SIGN_DATA] on account [account] that names [fingerprint], or names no wallet when it
     * is null. It names [address], or no address when it is empty.
     */
    private fun algorandRequest(fingerprint: Int?, account: Long = 0L, address: String = ""): AppRequest {
        val components = listOf(44L to true, 283L to true, account to true, 0L to false, 0L to false).flatMap { (index, hardened) -> listOf(Cbor.Uint(index), Cbor.Bool(hardened)) }
        val keypath = buildList<Pair<Cbor, Cbor>> {
            add(Cbor.Uint(1L) to Cbor.Arr(components))
            fingerprint?.let { add(Cbor.Uint(2L) to Cbor.Uint(it.toLong() and 0xFFFF_FFFFL)) }
        }
        val fields = listOf(
            Cbor.Uint(1L) to Cbor.Tagged(37, Cbor.Bytes(SignFlowAlgorandTest.REQUEST_ID)),
            Cbor.Uint(2L) to Cbor.Bytes(SignFlowAlgorandTest.SIGN_DATA),
            Cbor.Uint(3L) to Cbor.Tagged(304, Cbor.Dict(keypath)),
            Cbor.Uint(4L) to Cbor.Text(address),
            Cbor.Uint(5L) to Cbor.Text("lumio"),
            Cbor.Uint(6L) to Cbor.Uint(AlgoSignType.TRANSACTION.wire.toLong()),
        )
        val cbor = Cbor.encode(Cbor.Dict(fields))
        return assertIs<ParseOutcome.Parsed>(AlgorandRequestParser.parse(AlgoSignRequest.UR_TYPE, cbor, ParserLimits())).request
    }

    /** [this] with every derivation of input [index] replaced by [derivation], as a request built in code can carry it. */
    private fun Psbt.withDerivation(index: Int, derivation: KeyPathWithMaster): Psbt = copy(
        inputs = inputs.mapIndexed { i, input ->
            if (i != index) {
                input
            } else {
                assertIs<Input.WitnessInput.PartiallySignedWitnessInput>(input).copy(derivationPaths = input.derivationPaths.mapValues { derivation })
            }
        },
    )

    private fun bitcoinRequest(psbt: Psbt, vararg fingerprints: Int, urType: String = "crypto-psbt"): AppRequest = AppRequest(
        RequestHeader(
            app = bitcoinManifest.id,
            chain = bitcoinManifest.networks.single { it.testnet }.chainId,
            kind = RequestKind.TRANSACTION,
            signers = fingerprints.map { SignerRef(it, listOf(PathStep(84, hardened = true), PathStep(1, hardened = true), PathStep(0, hardened = true))) },
            requestId = null,
        ),
        BtcPsbt.requestBody(urType, Psbt.write(psbt).toByteArray()),
    )

    /** The Bitcoin request of [psbt] whose header names [chain] and [signers], as the parser makes it, with the PSBT's own bytes as its body. */
    private fun bitcoinRequestNaming(psbt: Psbt, chain: ChainId, signers: List<SignerRef>): AppRequest = AppRequest(
        RequestHeader(app = bitcoinManifest.id, chain = chain, kind = RequestKind.TRANSACTION, signers = signers, requestId = null),
        BtcPsbt.requestBody("crypto-psbt", Psbt.write(psbt).toByteArray()),
    )

    /** The signer reference of native segwit [account]: its master fingerprint and its account path m/84'/coin'/account'. */
    private fun accountRefOf(account: BtcAccount): SignerRef = SignerRef(
        account.masterFingerprint.toInt(),
        listOf(PathStep(84, hardened = true), PathStep(account.network.coinType, hardened = true), PathStep(account.accountIndex, hardened = true)),
    )

    /** The frames of the response [BitcoinSigner] makes for [request] under [approval], signed with the test wallet's keys. */
    private fun expectedFrames(request: AppRequest, approval: Approval): List<String> {
        val response = BitcoinSigner().sign(BitcoinSigner().decode(request), approval, WalletKeyAccess(seed()))
        return partsOf(framesOf(UR(response.urType, response.cbor), DEFAULT_MAX_FRAGMENT))
    }

    /** The ports of [ports], with the Parser Sandbox's answer to any scan set to [request]. The sandbox decodes the CBOR, which Robolectric cannot. */
    private fun scanningAs(ports: SignFlowPorts, request: AppRequest): SignFlowPorts = object : SignFlowPorts by ports {
        override suspend fun scan(parts: List<String>): ScanReply = ScanReply.App(request)
    }

    /**
     * A wallet whose stored secret cannot be read (a raw 00 byte in its passphrase, which writeUTF never writes) is refused as unreadable when
     * its Ethereum request is signed: nothing is signed, and the decode failure does not escape the sign port (#2972 review).
     */
    @Test
    fun anUnreadableSecretRefusesTheEthereumSignature() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val ready = reviewed(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprintOf(ports)))
            makeSecretUnreadable(session, id)

            assertFailsWith<WalletUnavailable> { runBlocking { ports.appSign(ready, approvalOf(ready)) } }
        } finally {
            session.close()
        }
    }

    /**
     * A wallet whose secret record is gone (a partial write, or a wallet removed while its review was open) is refused as unreadable when its
     * request is signed. The refusal is [UnreadableWallet], which the sign flow shows as the fixed text, so the wallet id in its message is never
     * shown or recorded (#3673).
     */
    @Test
    fun aWalletWithNoSecretRecordRefusesTheSignatureAsUnreadable() {
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val ready = reviewed(ports, id, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprintOf(ports)))
            assertTrue(VaultLayout(tmp.root).walletRecordFile(id, WalletRecords.SECRET).delete())

            assertFailsWith<UnreadableWallet> { runBlocking { ports.appSign(ready, approvalOf(ready)) } }
        } finally {
            session.close()
        }
    }

    /** The Bitcoin review reads the seed, so a wallet whose stored secret cannot be read is refused as unreadable there, and when signing. */
    @Test
    fun anUnreadableSecretRefusesTheBitcoinReviewAndSignature() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val account = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val ports = VaultSignPorts(context, holderOf(session))
            val request = bitcoinRequest(paidPsbt(account), account.masterFingerprint.toInt())
            val ready = reviewed(ports, id, request)
            makeSecretUnreadable(session, id)

            assertFailsWith<WalletUnavailable> { runBlocking { ports.appPrepare(id, request) } }
            assertFailsWith<WalletUnavailable> { runBlocking { ports.appSign(ready, approvalOf(ready)) } }
        } finally {
            session.close()
        }
    }

    /**
     * Through the one sign flow, a wallet whose stored secret cannot be read shows the unreadable-wallet refusal: for a Bitcoin request at its
     * review, and for an Ethereum request when the approved request is signed. Nothing is signed.
     */
    @Test
    fun anUnreadableSecretIsRefusedThroughTheFlow() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val account = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val ports = VaultSignPorts(context, holderOf(session))
            val evm = SignFlow(acceptingPassword(scanningAs(ports, evmRequest(transfer(MONAD), MONAD, fingerprint = fingerprintOf(ports)))), id)
            runBlocking { evm.onScanned("eth-sign-request") }
            assertIs<SignStep.AppReview>(evm.state.value).ready.review.checkLabels().forEach { evm.tick(it, true) }
            evm.approve()
            assertIs<SignStep.AppConfirming>(evm.state.value)
            makeSecretUnreadable(session, id)

            runBlocking { evm.confirm("the password".toCharArray()) }
            val bitcoin = SignFlow(scanningAs(ports, bitcoinRequest(paidPsbt(account), account.masterFingerprint.toInt())), id)
            runBlocking { bitcoin.onScanned("crypto-psbt") }

            assertEquals(SignStep.Refused("The wallet could not be read. Nothing was signed."), evm.state.value)
            assertEquals(SignStep.Refused("The wallet could not be read. Nothing was signed."), bitcoin.state.value)
        } finally {
            session.close()
        }
    }

    /**
     * A Bitcoin record that does not open refuses a Bitcoin request as an unreadable wallet, through the real ports and the one sign flow, and
     * never as an App to install; the wallet's other Apps stay installed (#3045, #3208 review).
     */
    @Test
    fun anUnreadableAppRecordIsRefusedAndNeverOfferedAsAnInstall() {
        val (session, id) = sessionWithWallet()
        try {
            WalletStore(session).addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
            val account = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
            val file = VaultLayout(tmp.root).walletRecordFile(id, WalletRecords.BITCOIN)
            val bytes = file.readBytes()
            bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 1).toByte()
            file.writeBytes(bytes)
            val ports = VaultSignPorts(context, holderOf(session))

            assertFailsWith<WalletUnavailable> { runBlocking { ports.isInstalled(id, WalletApp.BITCOIN) } }
            assertTrue(runBlocking { ports.isInstalled(id, WalletApp.SOLANA) })
            val bitcoin = SignFlow(scanningAs(ports, bitcoinRequest(paidPsbt(account), account.masterFingerprint.toInt())), id)
            runBlocking { bitcoin.onScanned("crypto-psbt") }
            assertEquals(SignStep.Refused("The wallet could not be read. Nothing was signed."), bitcoin.state.value)
        } finally {
            session.close()
        }
    }

    /** Overwrites the stored secret of wallet [id] with one whose passphrase holds a raw 00 byte, a form writeUTF never writes. */
    private fun makeSecretUnreadable(session: VaultSession, id: String) {
        val head = WalletRecords.encodeSecret(words, null).dropLast(1) // the last byte is the "no passphrase" flag
        val passphrase = listOf(0x61.toByte(), 0x00.toByte())
        session.putRecord(id, WalletRecords.SECRET, (head + 1.toByte() + 0.toByte() + passphrase.size.toByte() + passphrase).toByteArray())
    }

    /** The ports of [ports], with every App Password accepted. */
    private fun acceptingPassword(ports: SignFlowPorts): SignFlowPorts = object : SignFlowPorts by ports {
        override suspend fun checkPassword(password: CharArray): PasswordCheck = PasswordCheck.Accepted
    }

    /** A vault session holding one wallet of [words], and that wallet's id. The caller closes the session. */
    private fun sessionWithWallet(): Pair<VaultSession, String> {
        val session = openVaultSession(VaultLayout(tmp.root), ByteArray(32) { (it + 5).toByte() })
        val store = WalletStore(session)
        val id = store.create(name = "MAIN", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.installAll(id)
        return session to id
    }

    /** The session of [sessionWithWallet] with one more account, so the wallet holds accounts 0 and 1, as a Rabby request for index 1 needs. */
    private fun sessionWithTwoAccounts(): Pair<VaultSession, String> {
        val (session, id) = sessionWithWallet()
        WalletStore(session).addAccounts(id, 1, BulkCap.DEFAULT.accounts)
        return session to id
    }

    /** A gate that reads and writes through [session], as the open vault does. */
    private fun holderOf(session: VaultSession): VaultGate {
        val vault = Vault(
            VaultLayout(File(tmp.root, "vault")),
            MemoryKeystore(),
            FakeClock(),
            KdfParams(memoryKiB = 8 * 1024, iterations = 1),
        )
        val gate = testVaultGate(vault)
        gate.adopt(session, gate.unlockEpoch())
        return gate
    }

    private fun seed(): ByteArray = Mnemonic.of(words).use { it.deriveSeed("") }

    /** The master fingerprint of the one wallet [ports] shows. */
    private fun fingerprintOf(ports: VaultSignPorts): Int = checkNotNull(runBlocking { ports.wallets() }.single().masterFingerprint)

    /**
     * The request a wallet sends for [signData] on account [index] of the wallet with [fingerprint], parsed as the Parser Sandbox parses it. It names
     * [address], or no address when it is null.
     */
    private fun solanaRequest(
        signData: ByteArray,
        fingerprint: Int,
        index: Long = 0L,
        requestId: ByteArray? = REQUEST_ID,
        address: ByteArray? = null,
    ): AppRequest {
        val path = listOf(44L to true, 501L to true, index to true)
        val cbor = SolanaRequestFixtures.requestCbor(signData, fingerprint, path, requestId, address)
        return assertIs<ParseOutcome.Parsed>(SolanaRequestParser.parse(SolSignRequest.UR_TYPE, cbor, ParserLimits())).request
    }

    /** The review of [request] against wallet [id], which must pass every check. */
    private fun reviewed(ports: VaultSignPorts, id: String, request: AppRequest): AppPrepared.Ready =
        assertIs<AppPrepared.Ready>(runBlocking { ports.appPrepare(id, request) })

    /** The approval of [ready] with every check of its review ticked. */
    private fun approvalOf(ready: AppPrepared.Ready): Approval =
        assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

    /** The eth-sign-request a wallet sends for the personal message [text] from account 0 of the wallet with [fingerprint], on Monad. */
    private fun personalMessage(text: String, fingerprint: Int): AppRequest =
        evmRequest(text.toByteArray(Charsets.UTF_8), MONAD, fingerprint = fingerprint, dataType = DataType.PERSONAL_MESSAGE)

    /** The frames [ports] answers [request] with, once it is reviewed and every check of its review is ticked. */
    private fun signedFrames(ports: VaultSignPorts, id: String, request: AppRequest): List<String> {
        val ready = reviewed(ports, id, request)
        val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))
        return runBlocking { ports.appSign(ready, approval) }
    }

    /** The request an Arbitrum wallet sends for the Hyperliquid L1 Agent message, which names the master [fingerprint]. */
    private fun hyperliquidRequest(fingerprint: Int): AppRequest =
        evmRequest(HYPERLIQUID_AGENT.toByteArray(Charsets.UTF_8), ARBITRUM, fingerprint = fingerprint, dataType = DataType.TYPED_DATA)

    /** The frames the sign path gives for the typed message [json] under [key]: its digest, signed once, as the chain app signs it. */
    private fun expectedTypedFrames(json: String, key: ByteArray): List<String> {
        val typed = assertIs<TypedDataParser.Result.Ok>(TypedDataParser.parse(json.toByteArray(Charsets.UTF_8))).data
        val signature = TypedDataSigner.signatureOf(typed, EvmFixtures.singleKeySigner(key))
        return partsOf(EthSignatureEncoder.encode(EVM_REQUEST_ID, signature))
    }

    /**
     * The address the signature in [frames] under answer key [key] recovers to, over the digest of the transaction [signData] that was signed. Key 2
     * is the request's signature, and key 4 the signature of its cancel (#2806).
     */
    private fun recoveredSignerOf(frames: List<String>, signData: ByteArray, key: Long = 2L): String {
        assertEquals(1, frames.size)
        val scanner = UrScanner()
        assertTrue(scanner.receive(frames.single()))
        val ur = assertNotNull(scanner.result())
        val fields = (Cbor.decode(ur.cborBytes) as Cbor.Dict).entries.associate { (field, value) -> (field as Cbor.Uint).value to value }
        val signature = (fields.getValue(key) as Cbor.Bytes).value
        // A legacy transaction's v is its EIP-155 value, 2 * chain id + 35 + recovery id, which takes two bytes.
        val v = BigInteger(1, signature.copyOfRange(64, signature.size)).toInt()
        val recoveryId = if (signature.size == 66) v - (2 * MONAD + 35).toInt() else v
        return EvmFixtures.recoveredAddress(Hash.sha3(signData), signature.copyOfRange(0, 32), signature.copyOfRange(32, 64), recoveryId)
    }

    /** The frames the sign path gave for the transaction [signData] under [key], before the sign flow moved to the chain app. */
    private fun expectedEvmFrames(signData: ByteArray, key: ByteArray): List<String> {
        val tx = assertIs<UnsignedTx.Result.Ok>(UnsignedTx.decode(signData, DataType.TRANSACTION)).tx
        val signed = EvmSigned(tx.signedFields())
        return partsOf(EthSignatureEncoder.encode(EVM_REQUEST_ID, TxSigner.signatureOf(signData, signed, EvmFixtures.singleKeySigner(key))))
    }

    /** The private key of account [index] of the test wallet. */
    private fun walletKey(index: Int): ByteArray = HdWallet(seed()).privateKey(index)

    /** A legacy transfer of [value] wei, one by default, on [chainId], encoded as a wallet sends it for signing. */
    private fun transfer(chainId: Long, value: BigInteger = BigInteger.ONE): ByteArray = TransactionEncoder.encode(
        RawTransaction.createTransaction(
            BigInteger.valueOf(3),
            BigInteger.valueOf(20_000_000_000L),
            BigInteger.valueOf(60_000),
            RECIPIENT,
            value,
            "0x",
        ),
        chainId,
    )

    /**
     * The eth-sign-request a wallet sends for [signData] on chain [chainId], parsed as the Parser Sandbox parses it. Its path is account [account]
     * m/44'/60'/[account]'/0/0. It names the master [fingerprint] of a Mnemonic wallet, or, for a Single Key, only its [address].
     */
    private fun evmRequest(
        signData: ByteArray,
        chainId: Long,
        fingerprint: Int? = null,
        account: Long = 0L,
        address: ByteArray? = null,
        dataType: DataType = DataType.TRANSACTION,
        bip44Index: Long? = null,
        cancel: ByteArray? = null,
    ): AppRequest {
        // The Ledger Live key of [account], or the BIP44 address key of [bip44Index], which Rabby derives from the account 0 key.
        val steps = bip44Index?.let { listOf(44L to true, 60L to true, 0L to true, 0L to false, it to false) }
            ?: listOf(44L to true, 60L to true, account to true, 0L to false, 0L to false)
        val keypath = buildList<Pair<Cbor, Cbor>> {
            add(Cbor.Uint(1) to Cbor.Arr(steps.flatMap { (index, hardened) -> listOf(Cbor.Uint(index), Cbor.Bool(hardened)) }))
            fingerprint?.let { add(Cbor.Uint(2) to Cbor.Uint(it.toLong() and 0xFFFF_FFFFL)) }
        }
        val fields = buildList<Pair<Cbor, Cbor>> {
            add(Cbor.Uint(1) to Cbor.Tagged(37, Cbor.Bytes(EVM_REQUEST_ID)))
            add(Cbor.Uint(2) to Cbor.Bytes(signData))
            add(Cbor.Uint(3) to Cbor.Uint(dataType.wire.toLong()))
            add(Cbor.Uint(4) to Cbor.Uint(chainId))
            add(Cbor.Uint(5) to Cbor.Tagged(304, Cbor.Dict(keypath)))
            address?.let { add(Cbor.Uint(6) to Cbor.Bytes(it)) }
            cancel?.let { add(Cbor.Uint(8) to Cbor.Bytes(it)) }
        }
        return assertIs<ParseOutcome.Parsed>(EvmRequestParser.parse(EthSignRequest.UR_TYPE, Cbor.encode(Cbor.Dict(fields)), ParserLimits())).request
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        const val MONAD = 10143L
        const val POLYGON = 137L
        const val ARBITRUM = 42161L
        const val RECIPIENT = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
        val EVM_REQUEST_ID = ByteArray(16) { 0x33 }
        val BITCOIN_MAINNET = bitcoinManifest.networks.single { !it.testnet }.chainId
        val BITCOIN_TESTNET4 = bitcoinManifest.networks.single { it.testnet }.chainId

        /** A Hyperliquid L1 Agent message: its domain names chain 1337, and its connection ID is the dummy one of the Hyperliquid SDK's signing tests. */
        const val HYPERLIQUID_AGENT = """{"types":{"Agent":[{"name":"source","type":"string"},{"name":"connectionId","type":"bytes32"}],""" +
            """"EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},{"name":"chainId","type":"uint256"},""" +
            """{"name":"verifyingContract","type":"address"}]},"primaryType":"Agent","domain":{"chainId":1337,"name":"Exchange",""" +
            """"verifyingContract":"0x0000000000000000000000000000000000000000","version":"1"},"message":{"source":"a",""" +
            """"connectionId":"0xf528daee6a0bd11407b483cfcd9a48c56884180b70ee86f124053e5fc1bf4d57"}}"""

        /** The same Agent message with another connection ID: its domain is the same, and its message hash is not. */
        val OTHER_AGENT: String = HYPERLIQUID_AGENT.replace(
            "0xf528daee6a0bd11407b483cfcd9a48c56884180b70ee86f124053e5fc1bf4d57",
            "0x" + "ab".repeat(32),
        )
    }
}
