package app.lumio.market.sign

import app.airvault.chains.evm.signer.InnerCall
import app.airvault.chains.evm.signer.MulticallShape
import app.airvault.chains.evm.signer.encodeMulticall
import app.lumio.market.MarketApp
import app.lumio.market.MarketApps
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.sign.tradingkey.SignPayload
import app.lumio.market.sign.tradingkey.TradingKeyCheck
import app.lumio.market.sign.tradingkey.TradingKeyDecision
import app.lumio.market.sign.tradingkey.TradingKeyKind
import app.lumio.market.sign.tradingkey.TradingKeyReading
import app.lumio.market.sign.tradingkey.TradingKeyRefusal
import app.lumio.market.sign.tradingkey.TradingKeyWarning
import app.lumio.market.sign.tradingkey.solanaGrantAlone
import fr.acinq.bitcoin.Base58
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

private const val AGENT = "0x5FbDB2315678afecb367f032d93F642f64180aa3"
private const val AGENT_LOWER = "0x5fbdb2315678afecb367f032d93f642f64180aa3"
private const val ZERO = "0x0000000000000000000000000000000000000000"
private const val HL_HOST = "app.hyperliquid.xyz"
private const val ASTER_HOST = "www.asterdex.com"

class TradingKeyTest {
    private val none = MarketApps.ALL.map { it.copy(tradingKeyAllowed = false) }
    private val all = MarketApps.ALL.map { it.copy(tradingKeyAllowed = true) }

    private fun typed(
        primaryType: String,
        members: List<Triple<String, String, Any>>,
        name: String = "HyperliquidSignTransaction",
        chainId: Int = 42161,
    ): SignPayload {
        val types = members.joinToString(",") { """{"name":"${it.first}","type":"${it.second}"}""" }
        val values = members.joinToString(",") { (member, _, value) ->
            val json = if (value is String) "\"$value\"" else value.toString()
            "\"$member\":$json"
        }
        val document = """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},
            {"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],"$primaryType":[$types]},
            "primaryType":"$primaryType","domain":{"name":"$name","version":"1","chainId":$chainId,"verifyingContract":"$ZERO"},
            "message":{$values}}"""
        return SignPayload.Typed(document.toByteArray())
    }

    private fun hyperliquid(type: String = "address", value: String = AGENT_LOWER, chainId: Int = 42161, name: String = "HyperliquidSignTransaction") =
        typed("HyperliquidTransaction:ApproveAgent", listOf(Triple("agentAddress", type, value)), name, chainId)

    private fun aster(primaryType: String = "ApproveAgent", canWithdraw: Pair<String, Any>? = "bool" to false, chainId: Int = 56) = typed(
        primaryType,
        listOfNotNull(Triple("AgentAddress", "string", AGENT_LOWER), canWithdraw?.let { Triple("CanWithdraw", it.first, it.second) }),
        "AsterSignTransaction",
        chainId,
    )

    private fun asterMsg(msg: String, chainId: Int = 56) = typed("Message", listOf(Triple("msg", "string", msg)), "AsterSignTransaction", chainId)

    private val goodMsg = "user=$ZERO&nonce=1&agentName=a&agentAddress=$AGENT_LOWER&expired=2&canSpotTrade=true&canWithdraw=false&ipWhitelist="

    private fun gmx(shouldAdd: Boolean = true, expiresAt: Int = 9, count: Int = 9, name: String = "GmxBaseGelatoRelayRouter") = typed(
        "SubaccountApproval",
        listOf(
            Triple("subaccount", "address", AGENT_LOWER),
            Triple("shouldAdd", "bool", shouldAdd),
            Triple("expiresAt", "uint256", expiresAt),
            Triple("maxAllowedCount", "uint256", count),
        ),
        name,
    )

    private val lighterPub = "ab".repeat(40)
    private val register = "Register Lighter Account\n\npubkey: 0x$lighterPub\nnonce: 0x0000000000000001\naccount index: 0x0000000000000002\n" +
        "api key index: 0x0000000000000003\nOnly sign this message for a trusted client!"
    private val lighterEcdsaPub = "02" + "ab".repeat(32)
    private val registerEcdsa = "Register Lighter Account\n\npubkey: 0x$lighterEcdsaPub\nnonce: 0x0000000000000001\naccount index: 0x0000000000000002\n" +
        "api key index: 0x0000000000000003\nexpired at: 0x0000019b2a1c0000\nchainId: 0x0000000000000130"

    private fun message(text: String) = SignPayload.Message(text.toByteArray())

    private fun call(hex: String) = SignPayload.Transaction(bytes(hex))

    private val delegate = "604755cf" + "0".repeat(24) + AGENT_LOWER.drop(2)
    private val addSubaccount = "3914f217" + "0".repeat(24) + AGENT_LOWER.drop(2)
    private val otherSubaccount = "3914f217" + "0".repeat(24) + "11".repeat(20)
    private val transfer = "a9059cbb" + "0".repeat(128)

    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun batch(vararg calls: String, shape: MulticallShape = MulticallShape.BYTES_ARRAY): String {
        val target = if (shape.hasTarget) ZERO else null
        val allowFailure = if (shape.hasAllowFailure) false else null
        val inner = calls.map { InnerCall(target, allowFailure, null, bytes(it), null, null) }
        return encodeMulticall(shape, null, inner)!!.joinToString("") { "%02x".format(it) }
    }

    private val wallet = ByteArray(32) { 1 }
    private val traderAccount = ByteArray(32) { 2 }
    private val newKey = ByteArray(32) { 7 }
    private val program = { text: String -> Base58.decode(text) }
    private val drift = program("dRiftyHA39MWEi3m9aunc5MzRF1JYuBsbn6VPcn33UH")
    private val phoenix = program("EtrnLzgbS7nMMy5fbD42kXiUzGg8XQzJ972Xtk1cjWih")
    private val computeBudget = program("ComputeBudget111111111111111111111111111111")
    private val system = ByteArray(32)
    private val driftDelegate = bytes("8bcd8d8d71245ebb")
    private val phoenixDelegate = bytes("03a4c06a775b7ae0")

    /** A legacy Solana message: [keys], then the instructions as (program index, account indices, data). */
    private fun solanaMessage(keys: List<ByteArray>, vararg instructions: Triple<Int, List<Int>, ByteArray>): SignPayload.SolanaTransaction {
        val header = byteArrayOf(1, 0, 0, keys.size.toByte()) + keys.fold(ByteArray(0), ByteArray::plus) + ByteArray(32) { 0x42 }
        val body = instructions.fold(byteArrayOf(instructions.size.toByte())) { sum, (index, accounts, data) ->
            sum + byteArrayOf(index.toByte(), accounts.size.toByte()) + ByteArray(accounts.size) { accounts[it].toByte() } + byteArrayOf(data.size.toByte()) + data
        }
        return SignPayload.SolanaTransaction(header + body)
    }

    private fun driftGrant(delegate: ByteArray = newKey, sub: Int = 0) =
        solanaMessage(listOf(wallet, traderAccount, drift), Triple(2, listOf(1, 0), driftDelegate + byteArrayOf(sub.toByte(), 0) + delegate))

    private fun phoenixGrant(accounts: List<Int> = listOf(2, 2, 2, 0, 1, 3), data: ByteArray = phoenixDelegate) =
        solanaMessage(listOf(wallet, traderAccount, phoenix, newKey), Triple(2, accounts, data))

    private val dydx = typed("dYdX", listOf(Triple("action", "string", "dYdX Chain Onboarding")), "dYdX Chain", 1)

    /** Every recorded kind with a readable trade-only key, and the listed host it belongs to. */
    private val recorded: List<Triple<String, SignPayload, String>> = listOf(
        Triple(HL_HOST, hyperliquid(), AGENT),
        Triple(HL_HOST, hyperliquid(chainId = 421614), AGENT),
        Triple(ASTER_HOST, aster(), AGENT),
        Triple(ASTER_HOST, aster("UpdateAgent"), AGENT),
        Triple(ASTER_HOST, asterMsg(goodMsg), AGENT),
        Triple(ASTER_HOST, asterMsg(goodMsg, chainId = 1666), AGENT),
        Triple("app.lighter.xyz", message(register), "0x$lighterPub"),
        Triple("app.lighter.xyz", message(registerEcdsa), "0x$lighterEcdsaPub"),
        Triple("app.gmx.io", gmx(), AGENT),
        Triple("gains.trade", call(delegate), AGENT),
        Triple("app.gmx.io", call(addSubaccount), AGENT),
        Triple("app.gmx.io", call(batch(transfer, addSubaccount, addSubaccount)), AGENT),
        Triple("app.drift.trade", driftGrant(), Base58.encode(newKey)),
        Triple("www.phoenix.trade", phoenixGrant(), Base58.encode(newKey)),
    )

    private fun decide(host: String, payload: SignPayload, apps: List<MarketApp> = all) =
        TradingKeyCheck.decide(SiteOrigin.of("https://$host/")!!, "Demo 0", payload, apps)

    private fun refused(host: String, listed: Boolean) = TradingKeyDecision.Refused(TradingKeyRefusal(host, listed))

    @Test
    fun anAllowedSiteGetsTheWarningWithTheKeyOfEveryRecordedKind() {
        recorded.forEach { (host, payload, key) ->
            assertEquals(TradingKeyDecision.Warn(TradingKeyWarning(host, "Demo 0", key, onSolana = payload is SignPayload.SolanaTransaction)), decide(host, payload), "$host $key")
        }
    }

    @Test
    fun anUnlistedSiteNeverProducesARequestForLensly() {
        (recorded.map { it.second } + dydx).forEach {
            assertEquals(refused("beefy.finance", listed = false), decide("beefy.finance", it))
        }
        assertEquals(refused("$HL_HOST:8443", listed = false), decide("$HL_HOST:8443", hyperliquid()))
    }

    @Test
    fun aListedSiteWithoutTheFlagNeverProducesARequestForLensly() {
        recorded.forEach { (host, payload, _) -> assertEquals(refused(host, listed = true), decide(host, payload, none)) }
    }

    @Test
    fun anAllowedSiteGetsNoKeyOfAnotherProduct() {
        recorded.forEach { (host, payload, _) ->
            val other = if (host == HL_HOST) ASTER_HOST else HL_HOST
            assertEquals(refused(other, listed = true), decide(other, payload))
        }
    }

    @Test
    fun aDerivedKeyOrAnApprovalOfNoKnownProductIsRefusedEverywhere() {
        val elsewhere = listOf(
            "dydx.trade" to dydx,
            "dydx.trade" to typed("dYdX", listOf(Triple("action", "string", "x")), "Other", 1),
            "dydx.trade" to typed("Onboarding", listOf(Triple("action", "string", "x")), "dYdX Chain", 1),
            HL_HOST to typed("ApproveAgent", listOf(Triple("agentAddress", "address", AGENT_LOWER)), "SomethingElse"),
            HL_HOST to typed("ApproveAgent", listOf(Triple("agentAddress", "address", AGENT_LOWER)), chainId = 1),
            HL_HOST to typed("ApproveAgent", listOf(Triple("agentAddress", "address", AGENT_LOWER)), "Exchange", 1),
            "app.gmx.io" to gmx(name = "SomethingElse"),
            // Hyperliquid's domains with a type it does not sign on them.
            HL_HOST to typed("ApproveAgent", listOf(Triple("agentAddress", "address", AGENT_LOWER)), "Exchange", 1337),
            HL_HOST to typed("ApproveAgent", listOf(Triple("agentAddress", "address", AGENT_LOWER))),
            // AsterDex approvals on a domain that the registry does not record for them.
            ASTER_HOST to aster("UpdateAgent", chainId = 1666),
            ASTER_HOST to aster("UpdateAgent", chainId = 1),
            ASTER_HOST to aster("ApproveAgent", chainId = 1),
            ASTER_HOST to asterMsg(goodMsg, chainId = 1),
        )
        elsewhere.forEachIndexed { index, (host, payload) -> assertEquals(refused(host, listed = true), decide(host, payload), "case $index") }
    }

    @Test
    fun anAgentUpdateOnADomainNamedOtherThanAsterIsRefusedForEverySite() {
        // The AsterDex labelled branch reads UpdateAgent only on AsterSignTransaction; any other domain name must still be refused.
        val updates = listOf(
            typed("UpdateAgent", listOf(Triple("AgentAddress", "string", AGENT_LOWER), Triple("CanWithdraw", "bool", false)), "SomethingElse"),
            typed("UpdateAgent", listOf(Triple("agentAddress", "address", AGENT_LOWER)), "SomethingElse", 1666),
        )
        updates.forEachIndexed { index, payload ->
            assertEquals(refused("beefy.finance", listed = false), decide("beefy.finance", payload), "unlisted case $index")
            assertEquals(refused(ASTER_HOST, listed = true), decide(ASTER_HOST, payload), "listed case $index")
        }
    }

    @Test
    fun aNamespacePrefixOnAnAsterDexOrHyperliquidApprovalIsStillARequestButOfNoKnownProduct() {
        val prefixed = listOf(
            asterMsg(goodMsg).let { SignPayload.Typed(String(( it as SignPayload.Typed).document).replace("\"Message\"", "\"Ns:Message\"").toByteArray()) },
            aster("Ns:ApproveAgent"),
            aster("Ns:UpdateAgent"),
            typed("Ns:ApproveAgent", listOf(Triple("agentAddress", "address", AGENT_LOWER))),
        )
        prefixed.forEachIndexed { index, payload ->
            val reading = TradingKeyReading.of(payload)
            assertEquals(TradingKeyKind.UNKNOWN_AGENT, (reading as? TradingKeyReading.Found)?.kind, "case $index: $reading")
        }
    }

    /** lighter-go, IsZeroSchnorrPubKey and IsZeroECDSAPubKey: the zero key revokes, so it grants nothing. */
    @Test
    fun aLighterRevocationIsANormalRequest() {
        val revocations = listOf(
            register.replace(lighterPub, "00".repeat(40)),
            registerEcdsa.replace(lighterEcdsaPub, "02" + "00".repeat(32)),
        )
        for (text in revocations) {
            for (host in listOf("app.lighter.xyz", "app.gmx.io", "beefy.finance")) {
                assertEquals(TradingKeyDecision.NotTradingKey, decide(host, message(text), MarketApps.ALL), "$host $text")
            }
        }
    }

    @Test
    fun aKeyThatCannotBeReadIsRefused() {
        val unread = listOf(
            HL_HOST to hyperliquid("string", "not an address"),
            HL_HOST to hyperliquid("bytes32", "0x" + "11".repeat(32)),
            HL_HOST to typed("HyperliquidTransaction:ApproveAgent", listOf(Triple("agentName", "string", "a"))),
            "app.lighter.xyz" to message("$register "),
            "app.lighter.xyz" to message("  register lighter account"),
            "app.lighter.xyz" to message("$registerEcdsa\nOnly sign this message for a trusted client!"),
            "app.lighter.xyz" to message(registerEcdsa.substringBefore("\nchainId")),
            "app.lighter.xyz" to message(registerEcdsa.replace("0x02ab", "0x04ab")),
            "app.lighter.xyz" to message(registerEcdsa.replace(lighterEcdsaPub, lighterEcdsaPub.dropLast(2))),
            "app.lighter.xyz" to message(registerEcdsa.replace(lighterEcdsaPub, lighterPub)),
            "app.lighter.xyz" to message(register.replace(lighterPub, lighterEcdsaPub)),
            "gains.trade" to call(delegate + "00"),
            "gains.trade" to call(delegate.dropLast(2)),
            "gains.trade" to call("604755cf" + "1" + delegate.drop(9)),
            "gains.trade" to call("604755cf"),
            ASTER_HOST to asterMsg(goodMsg.replace("agentAddress=$AGENT_LOWER", "agentAddress=0x12")),
            ASTER_HOST to asterMsg("$goodMsg&agentAddress=$ZERO"),
            ASTER_HOST to asterMsg("$goodMsg&AGENTADDRESS=$ZERO"),
            ASTER_HOST to asterMsg(goodMsg.replace("agentAddress=", "AgentAddress=")),
            ASTER_HOST to asterMsg("$goodMsg&x=%41"),
            ASTER_HOST to asterMsg("$goodMsg\\n"),
            ASTER_HOST to asterMsg("agent approval"),
        )
        unread.forEachIndexed { index, (host, payload) -> assertEquals(refused(host, listed = true), decide(host, payload), "case $index") }
    }

    @Test
    fun aGrantInsideABatchIsNotPassedOn() {
        val batches = listOf(
            batch(delegate),
            batch(transfer, addSubaccount),
            batch(batch(addSubaccount)),
            batch(delegate, shape = MulticallShape.AGGREGATE3),
            // A batch with a byte after its end still runs on a contract, and the shared reader does not read it.
            batch(addSubaccount) + "00",
        )
        batches.forEachIndexed { index, it -> assertEquals(refused("beefy.finance", listed = false), decide("beefy.finance", call(it)), "case $index") }
    }

    @Test
    fun aBatchThatNamesNoSingleKeyIsRefused() {
        val unread = listOf(
            batch(addSubaccount, otherSubaccount),
            batch(addSubaccount, batch(otherSubaccount)),
            batch(addSubaccount, delegate),
            batch(addSubaccount) + "00",
        )
        unread.forEachIndexed { index, it -> assertEquals(refused("app.gmx.io", listed = true), decide("app.gmx.io", call(it)), "case $index") }
    }

    @Test
    fun anAsterKeyThatIsNotShownBarredFromWithdrawingIsRefused() {
        val payloads = listOf(
            aster(canWithdraw = "bool" to true),
            aster(canWithdraw = null),
            aster(canWithdraw = "string" to "false"),
            aster("UpdateAgent", canWithdraw = "bool" to true),
            asterMsg(goodMsg.replace("canWithdraw=false", "canWithdraw=true")),
            asterMsg(goodMsg.replace("canWithdraw=false&", "")),
            asterMsg("$goodMsg&canWithdraw=true"),
            asterMsg("$goodMsg&canwithdraw=true"),
        )
        payloads.forEachIndexed { index, it -> assertEquals(refused(ASTER_HOST, listed = true), decide(ASTER_HOST, it), "case $index") }
    }

    @Test
    fun aGmxMessageIsNormalOnlyWhenItGrantsNothing() {
        assertEquals(TradingKeyDecision.NotTradingKey, decide("app.gmx.io", gmx(shouldAdd = false, expiresAt = 0, count = 0)))
        listOf(gmx(expiresAt = 0, count = 0), gmx(shouldAdd = false, count = 0), gmx(shouldAdd = false, expiresAt = 0)).forEach {
            assertTrue(decide("app.gmx.io", it) is TradingKeyDecision.Warn)
        }
    }

    @Test
    fun anUnrecordedFormatIsANormalSignRequest() {
        val normal = listOf(
            typed("HyperliquidTransaction:ApproveBuilderFee", listOf(Triple("builder", "string", AGENT_LOWER))),
            typed("Agent", listOf(Triple("source", "string", "a")), "Exchange", 1337),
            typed("ApproveBuilder", listOf(Triple("Builder", "string", AGENT_LOWER)), "AsterSignTransaction", 56),
            asterMsg("childAddress=$AGENT_LOWER&name=a&nonce=1&user=$ZERO&childSignature=0x1", chainId = 1666),
            typed("Permit", listOf(Triple("spender", "address", AGENT_LOWER))),
            message("Sign in to beefy.finance"),
            message("Lighter: Register Lighter Account"),
            call("a9059cbb" + "0".repeat(128)),
            // Another function whose selector starts with the same byte.
            call("60000000" + delegate.drop(8)),
            call("604755"),
            call(""),
            call(batch(transfer, transfer)),
            call(batch(transfer) + "00"),
            // A batch cut off after its selector, and one with no call.
            call("ac9650d8"),
            call("ac9650d8" + "20".padStart(64, '0') + "0".repeat(64)),
            // A master-account message whose sub account is named after the parameter, and another type that carries such a text.
            asterMsg("childAddress=$AGENT_LOWER&name=agentAddress&nonce=1&user=$ZERO&childSignature=0x1"),
            typed("ApproveBuilder", listOf(Triple("msg", "string", goodMsg)), "AsterSignTransaction", 56),
        )
        normal.forEachIndexed { index, it -> assertEquals(TradingKeyDecision.NotTradingKey, decide("beefy.finance", it), "case $index") }
    }

    @Test
    fun aDocumentThatCannotBeReadIsNotPassedOn() {
        assertEquals(TradingKeyDecision.Unreadable, decide(HL_HOST, SignPayload.Typed("{".toByteArray())))
        // The shared reader takes a colon in a type name only on a labelled domain, so this approval cannot be read at all.
        assertEquals(TradingKeyDecision.Unreadable, decide(HL_HOST, hyperliquid(chainId = 1)))
    }

    /** An app may be given the flag only when a kind of key is recorded for its domain, and every recorded domain is in the list. */
    @Test
    fun everyAllowedAppHasARecordedKind() {
        recorded.forEach { (host, payload, _) -> assertEquals(host, (TradingKeyReading.of(payload) as TradingKeyReading.Found).kind.domain) }
        assertEquals(TradingKeyReading.Found(TradingKeyKind.DYDX_DERIVATION, null), TradingKeyReading.of(dydx))
        val recordedDomains = TradingKeyKind.entries.mapNotNull { it.domain }.toSet()
        assertEquals(recorded.map { it.first }.toSet(), recordedDomains)
        assertTrue(MarketApps.ALL.filter { it.tradingKeyAllowed }.all { app -> recorded.any { it.first == app.domain } })
        assertTrue(MarketApps.ALL.filter { it.tradingKeyAllowed }.all { it.domain in recordedDomains })
        assertTrue(MarketApps.ALL.map { it.domain }.containsAll(recordedDomains))
    }

    @Test
    fun theFlagIsSetOnlyForHyperliquidLighterGmxAndDrift() {
        assertEquals(listOf("Hyperliquid", "Lighter", "GMX", "Drift"), MarketApps.ALL.filter { it.tradingKeyAllowed }.map { it.name })
    }

    @Test
    fun hyperliquidAndLighterRegistrationsGetTheWarningOnTheirOwnSiteOnly() {
        val registrations = listOf(
            Triple(HL_HOST, hyperliquid(), AGENT),
            Triple("app.lighter.xyz", message(register), "0x$lighterPub"),
            Triple("app.lighter.xyz", message(registerEcdsa), "0x$lighterEcdsaPub"),
        )
        registrations.forEach { (host, payload, key) ->
            assertEquals(TradingKeyDecision.Warn(TradingKeyWarning(host, "Demo 0", key)), decide(host, payload, MarketApps.ALL), "$host $key")
            assertEquals(refused("app.gmx.io", listed = true), decide("app.gmx.io", payload, MarketApps.ALL), "$host $key elsewhere")
            assertEquals(refused("beefy.finance", listed = false), decide("beefy.finance", payload, MarketApps.ALL), "$host $key unlisted")
        }
    }

    @Test
    fun aDriftDelegateOnItsSiteGetsTheWarningWithTheKeyAndAnythingElseIsRefused() {
        val real = MarketApps.ALL
        assertEquals(TradingKeyDecision.Warn(TradingKeyWarning("app.drift.trade", "Demo 0", Base58.encode(newKey), onSolana = true)), decide("app.drift.trade", driftGrant(), real))
        assertEquals(TradingKeyDecision.Warn(TradingKeyWarning("app.drift.trade", "Demo 0", Base58.encode(newKey), onSolana = true)), decide("app.drift.trade", driftGrant(sub = 3), real))
        assertEquals(refused("beefy.finance", listed = false), decide("beefy.finance", driftGrant(), real))
        // Another listed Solana site, and a Drift site that is not flagged.
        assertEquals(refused("jup.ag", listed = true), decide("jup.ag", driftGrant(), real))
        assertEquals(refused("app.drift.trade", listed = true), decide("app.drift.trade", driftGrant(), none))
        // A grant that is not exactly the recorded shape names no key.
        val short = solanaMessage(listOf(wallet, traderAccount, drift), Triple(2, listOf(1, 0), driftDelegate + ByteArray(33)))
        val long = solanaMessage(listOf(wallet, traderAccount, drift), Triple(2, listOf(1, 0), driftDelegate + ByteArray(35)))
        assertEquals(refused("app.drift.trade", listed = true), decide("app.drift.trade", short, real))
        assertEquals(refused("app.drift.trade", listed = true), decide("app.drift.trade", long, real))
    }

    @Test
    fun aDriftDelegateThatIsRemovedOrAnotherDriftCallIsANormalSignRequest() {
        val removal = driftGrant(ByteArray(32))
        val other = solanaMessage(listOf(wallet, traderAccount, drift), Triple(2, listOf(1, 0), bytes("8bcd8d8d71245ebc") + ByteArray(34)))
        val elsewhere = solanaMessage(listOf(wallet, traderAccount, newKey), Triple(2, listOf(1, 0), driftDelegate + ByteArray(34)))
        listOf(removal, other, elsewhere, SignPayload.SolanaTransaction(ByteArray(3))).forEachIndexed { index, it ->
            assertEquals(TradingKeyDecision.NotTradingKey, decide("beefy.finance", it, MarketApps.ALL), "case $index")
        }
    }

    @Test
    fun aPhoenixPositionAuthorityIsRefusedOnEverySiteBecauseItsSwapCanMoveCollateral() {
        val real = MarketApps.ALL
        assertEquals(refused("www.phoenix.trade", listed = true), decide("www.phoenix.trade", phoenixGrant(), real))
        assertEquals(refused("beefy.finance", listed = false), decide("beefy.finance", phoenixGrant(), real))
        // A grant of another shape names no key: the account list is not the six accounts, the data holds more than the tag, .
        listOf(phoenixGrant(accounts = listOf(2, 2, 2, 0, 1)), phoenixGrant(data = phoenixDelegate + byteArrayOf(0)))
            .forEachIndexed { index, it -> assertEquals(refused("www.phoenix.trade", listed = true), decide("www.phoenix.trade", it, all), "case $index") }
        // The wallet as its own position authority resets the delegation: it grants nothing.
        assertEquals(TradingKeyDecision.NotTradingKey, decide("www.phoenix.trade", phoenixGrant(accounts = listOf(2, 2, 2, 0, 1, 0)), real))
    }

    private fun instruction(program: ByteArray, data: ByteArray) = solanaMessage(listOf(wallet, traderAccount, program), Triple(2, listOf(0, 1), data))

    private val wsInit = bytes("288460dbb8c15008")
    private val wsChange = bytes("fccafcdbb31b548a")
    private val setPermission = bytes("467e29c2f5bd8008")
    private val setPermissionDelegated = bytes("23193944ff1aa1e5")
    private val setCapabilities = bytes("cfaa111535235897")

    /** Each other permission instruction: its program, a form that grants, and a form that only takes away. */
    private val permissions = listOf(
        Triple(drift, wsInit + byteArrayOf(1, 0, 0, 0) + newKey, wsInit + ByteArray(4)),
        Triple(drift, wsChange + newKey + byteArrayOf(1), wsChange + newKey + byteArrayOf(0)),
        Triple(phoenix, setPermission + byteArrayOf(0, 32, 0, 0, 0, 0, 0, 0, 0, 0), setPermission + ByteArray(10)),
        Triple(phoenix, setPermissionDelegated + byteArrayOf(16, 0, 0, 0, 0, 0, 0, 0, 0, 0), setPermissionDelegated + ByteArray(10)),
        Triple(phoenix, setCapabilities + byteArrayOf(2, 0, 0, 0, 0, 0, 1, 1), setCapabilities + byteArrayOf(2, 0, 0, 0, 0, 0, 1, 0)),
    )

    @Test
    fun everyOtherSolanaPermissionGrantIsRefusedOnEverySite() {
        permissions.forEachIndexed { index, (program, grant, _) ->
            listOf("app.drift.trade" to true, "www.phoenix.trade" to true, "beefy.finance" to false).forEach { (host, listed) ->
                assertEquals(refused(host, listed), decide(host, instruction(program, grant), all), "case $index $host")
                val fromTable = lookupMessage(listOf(wallet, traderAccount), listOf(1, 0), grant)
                assertEquals(refused(host, listed), decide(host, fromTable, all), "lookup $index $host")
            }
        }
    }

    @Test
    fun aSolanaPermissionThatOnlyTakesAwayOrIsOfAnotherProgramIsANormalSignRequest() {
        permissions.forEachIndexed { index, (program, grant, removal) ->
            assertEquals(TradingKeyDecision.NotTradingKey, decide("beefy.finance", instruction(program, removal), all), "removal $index")
            assertEquals(TradingKeyDecision.NotTradingKey, decide("beefy.finance", instruction(newKey, grant), all), "other program $index")
        }
    }

    /** Data of another shape is not read as a removal. Every byte of the Phoenix u64 permission bits is a grant. */
    @Test
    fun aSolanaPermissionOfAnotherShapeOrWithAnyBitIsRefused() {
        val bits = (0 until 8).map { at -> ByteArray(10).also { it[at] = 1 } }
        val cases = listOf(
            drift to wsInit + ByteArray(3),
            drift to wsInit + ByteArray(5),
            drift to wsChange + ByteArray(32),
            drift to wsChange + newKey + byteArrayOf(1, 0),
            phoenix to setPermission + ByteArray(7),
            phoenix to setPermissionDelegated + ByteArray(7),
            // No length word; a byte over; a length of 256 with no pairs; a length that is not the number of pairs; a first pair that is on.
            phoenix to setCapabilities + ByteArray(3),
            phoenix to setCapabilities + byteArrayOf(1, 0, 0, 0, 0, 0, 0),
            phoenix to setCapabilities + byteArrayOf(0, 1, 0, 0),
            phoenix to setCapabilities + byteArrayOf(2, 0, 0, 0, 0, 0),
            phoenix to setCapabilities + byteArrayOf(2, 0, 0, 0, 0, 1, 1, 0),
        ) + bits.map { phoenix to setPermission + it } + bits.map { phoenix to setPermissionDelegated + it }
        cases.forEachIndexed { index, (program, data) ->
            assertEquals(refused("beefy.finance", listed = false), decide("beefy.finance", instruction(program, data), all), "case $index")
        }
    }

    @Test
    fun aSolanaGrantWithAnotherInstructionIsNeverAlone() {
        val budget = Triple(3, listOf<Int>(), byteArrayOf(2, 1, 0, 0, 0))
        val transfer = Triple(4, listOf(0, 1), byteArrayOf(2, 0, 0, 0) + ByteArray(8))
        val grant = Triple(2, listOf(1, 0), driftDelegate + byteArrayOf(0, 0) + newKey)
        val keys = listOf(wallet, traderAccount, drift, computeBudget, system)
        assertTrue(solanaGrantAlone(solanaMessage(keys, grant).message))
        assertTrue(solanaGrantAlone(solanaMessage(keys, budget, grant, budget).message))
        assertTrue(!solanaGrantAlone(solanaMessage(keys, grant, transfer).message))
        assertTrue(!solanaGrantAlone(solanaMessage(keys, grant, grant).message))
        assertTrue(!solanaGrantAlone(solanaMessage(keys, budget).message))
        assertTrue(!solanaGrantAlone(ByteArray(2)))
    }

    /** A version 0 message of one instruction whose program, index [keys].size, is loaded from an address lookup table. */
    private fun lookupMessage(keys: List<ByteArray>, accounts: List<Int>, data: ByteArray): SignPayload.SolanaTransaction =
        SignPayload.SolanaTransaction(
            byteArrayOf(0x80.toByte(), 1, 0, 1, keys.size.toByte()) + keys.fold(ByteArray(0), ByteArray::plus) + ByteArray(32) { 0x42 } +
                byteArrayOf(1, keys.size.toByte(), accounts.size.toByte()) + ByteArray(accounts.size) { accounts[it].toByte() } + byteArrayOf(data.size.toByte()) + data +
                byteArrayOf(1) + ByteArray(32) { 5 } + byteArrayOf(0, 1, 0),
        )

    @Test
    fun aGrantWhoseProgramIsLoadedFromALookupTableIsRefusedOnEverySite() {
        val grants = listOf(
            "drift" to lookupMessage(listOf(wallet, traderAccount), listOf(1, 0), driftDelegate + byteArrayOf(0, 0) + newKey),
            "phoenix" to lookupMessage(listOf(wallet, traderAccount, newKey), listOf(2, 2, 2, 0, 1, 2), phoenixDelegate),
        )
        grants.forEach { (name, payload) ->
            assertEquals(refused("app.drift.trade", listed = true), decide("app.drift.trade", payload, MarketApps.ALL), name)
            assertEquals(refused("www.phoenix.trade", listed = true), decide("www.phoenix.trade", payload, MarketApps.ALL), name)
            assertEquals(refused("beefy.finance", listed = false), decide("beefy.finance", payload, MarketApps.ALL), name)
        }
        // An instruction of another shape from a lookup table is not a grant.
        val other = lookupMessage(listOf(wallet, traderAccount), listOf(1, 0), bytes("8bcd8d8d71245ebc") + ByteArray(34))
        assertEquals(TradingKeyDecision.NotTradingKey, decide("beefy.finance", other, MarketApps.ALL))
    }

    @Test
    fun aSolanaWarningDoesNotSendThePersonToLenslyForAKeyItDoesNotShow() {
        val solana = decide("app.drift.trade", driftGrant(), MarketApps.ALL) as TradingKeyDecision.Warn
        assertEquals(listOf("Lumio has not checked what else this key can do.", "Lensly shows this request as raw data and does not name the key."), solana.sheet.notes)
        assertTrue(solana.sheet.notes.none { "Check the key address on Lensly" in it })
        assertEquals("Check the key address on Lensly before you sign.", TradingKeyWarning("app.gmx.io", "Demo 0", "0x1").notes.last())
    }

    private fun word(value: Int) = "%064x".format(value)

    /** `bytes` as an ABI argument: its length, then its content padded to whole words. */
    private fun abiBytes(hex: String) = word(hex.length / 2) + hex.padEnd((hex.length + 63) / 64 * 64, '0')

    /** `execute(address,bytes)`-style wrapper (offset 0x40 after the address). The selector is arbitrary: the scan names no wrapper. */
    private fun execute(inner: String) = "1cff79cd" + word(0x11) + word(0x40) + abiBytes(inner)

    /** `execute(address,uint256,bytes)`: the smart account form, a value word before the offset. */
    private fun executeValue(inner: String) = "b61d27f6" + word(0x11) + word(0) + word(0x60) + abiBytes(inner)

    /** `executeBatch(bytes[])`: an array of bytes with a selector the decoder does not know. */
    private fun executeBatch(vararg inner: String): String {
        val items = inner.map { abiBytes(it) }
        var at = 32 * inner.size
        val offsets = items.map { word(at).also { _ -> at += it.length / 2 } }
        return "34fcd5be" + word(0x20) + word(inner.size) + offsets.joinToString("") + items.joinToString("")
    }

    @Test
    fun aGrantInsideAnUnrecognisedWrapperIsReadLikeATopLevelGrant() {
        val wrappers = mapOf(
            "execute(address,bytes) offset 0x20" to ("1cff79cd" + word(0x20) + abiBytes(addSubaccount)),
            "execute(address,bytes)" to execute(addSubaccount),
            "execute(address,uint256,bytes)" to executeValue(addSubaccount),
            "executeBatch(bytes[])" to executeBatch(transfer, addSubaccount),
            "wrapper in a wrapper" to execute(executeValue(addSubaccount)),
            "wrapper inside a multicall" to batch(transfer, execute(addSubaccount)),
            "multicall inside a wrapper" to execute(batch(transfer, addSubaccount)),
        )
        // A wrapper may carry a payment or other calls that the key-only warning does not mention, so it is refused, never warned.
        wrappers.forEach { (name, hex) ->
            assertEquals(refused("app.gmx.io", listed = true), decide("app.gmx.io", call(hex)), name)
            assertEquals(refused("beefy.finance", listed = false), decide("beefy.finance", call(hex)), "$name unlisted")
        }
        assertEquals(refused("gains.trade", listed = true), decide("gains.trade", call(executeBatch(delegate))))
        // A grant that is not exactly one call, or a length word that is not a plain number, is still a grant or no ABI length at all.
        assertEquals(refused("app.gmx.io", listed = true), decide("app.gmx.io", call(execute(addSubaccount + "00"))))
        assertEquals(refused("app.gmx.io", listed = true), decide("app.gmx.io", call(execute("3914f217"))))
        val notALength = "1cff79cd" + "ff".repeat(28) + "00000024" + addSubaccount
        assertEquals(TradingKeyDecision.NotTradingKey, decide("app.gmx.io", call(notALength)))
    }

    @Test(timeout = 10_000)
    fun aLargeCraftedCalldataIsReadInLinearTime() {
        // Every 32-byte word is a length that reaches the end of the data, the worst case of a scan that copies each announced length.
        val size = 4 * 1024 * 1024
        val crafted = ByteArray(size)
        for (at in 0 until size - 32 step 32) {
            val length = size - at - 32
            for (i in 0 until 4) crafted[at + 28 + i] = (length shr (8 * (3 - i))).toByte()
        }
        assertEquals(TradingKeyDecision.NotTradingKey, decide("app.gmx.io", SignPayload.Transaction(crafted)))
        // A grant at the end of the same data is still found.
        val grant = bytes(addSubaccount)
        val withGrant = crafted.copyOf(size - grant.size) + grant
        withGrant.fill(0, size - grant.size - 32, size - grant.size)
        for (i in 0 until 4) withGrant[size - grant.size - 4 + i] = (grant.size shr (8 * (3 - i))).toByte()
        assertEquals(refused("app.gmx.io", listed = true), decide("app.gmx.io", SignPayload.Transaction(withGrant)))
    }

    @Test
    fun aWrapperWithTwoDifferentKeysNamesNoneAndAWrapperWithoutAGrantStaysNormal() {
        assertEquals(refused("app.gmx.io", listed = true), decide("app.gmx.io", call(executeBatch(addSubaccount, otherSubaccount))))
        listOf(execute(transfer), executeValue(transfer), executeBatch(transfer, transfer), execute(batch(transfer)), execute("")).forEach {
            assertEquals(TradingKeyDecision.NotTradingKey, decide("app.gmx.io", call(it)))
        }
    }

    @Test
    fun theSheetsSayTheExactTexts() {
        val sheet = TradingKeyWarning(HL_HOST, "Demo 0", AGENT)
        assertEquals(
            listOf(
                "Allow Trading Without Lensly?",
                "Requested by app.hyperliquid.xyz",
                "After you sign, whoever holds this key can trade for your account without asking Lensly. Those trades can lose your funds.",
                "Account",
                "Trading key",
                "Lumio has not checked what else this key can do.",
                "Check the key address on Lensly before you sign.",
            ),
            listOf(sheet.title, sheet.requestedBy, sheet.warning, sheet.accountLabel, sheet.keyLabel) + sheet.notes,
        )
        val notice = TradingKeyRefusal("beefy.finance", listed = false)
        assertEquals("Trading Key Refused", notice.title)
        assertEquals("From beefy.finance", notice.from)
        assertEquals(
            "beefy.finance asked to let a key trade without Lensly. Lumio does not allow that for a site that is not in its list, so it did " +
                "not pass the request to Lensly.",
            notice.body,
        )
        assertEquals(
            "app.hyperliquid.xyz asked to let a key trade without Lensly. Lumio does not allow that request from this site, so it did not " +
                "pass the request to Lensly.",
            TradingKeyRefusal(HL_HOST, listed = true).body,
        )
    }
}
