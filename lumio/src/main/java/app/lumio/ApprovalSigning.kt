package app.lumio

import app.lensly.app.autoAccountName
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmReads
import app.lumio.evm.EvmSettingsStore
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.SiteBroadcast
import app.lumio.market.sign.SiteSignJob
import app.lumio.market.sign.broadcastSiteTransaction
import app.lumio.market.sign.approval.ApprovalDraft
import app.lumio.market.sign.approval.ApprovalReader
import app.lumio.market.sign.approval.ApprovalSigner
import app.lumio.market.sign.approval.ApprovalToken
import app.lumio.market.sign.transaction.SiteTransaction
import app.lumio.market.sign.transaction.SiteTransactions
import app.lumio.market.sign.transaction.lenslyRegistry
import app.lumio.pair.PairedWallets
import app.lumio.ui.home.tokenIcon
import app.lumio.ui.market.ApprovalSheet
import app.lumio.ui.market.approvalFactsOf
import app.lumio.ui.market.markOf
import app.lumio.ui.market.ownPendingOf
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The job of a site's request that is a token approval or a permit, or null for every other request. */
internal fun approvalJobs(app: LumioApp, vault: LumioVault, selection: NetworkSelection): suspend (SiteRequest.Signing) -> SiteSignJob? {
    val registry by lazy { lenslyRegistry(app.assets) }
    return { request ->
        withContext(Dispatchers.IO) {
            val settings = EvmSettingsStore.read(vault.session)
            val chain = EvmCatalog.chains(app.registry, settings).firstOrNull { it.chainId == request.chainId && it.chainId in settings.enabled }
            val wallet = PairedWallets.list(vault.session).active(selection) { it.id }
            val account = wallet?.evmAccounts?.firstOrNull { it.address.equals(request.account, ignoreCase = true) }
            if (chain == null || wallet == null || account == null) return@withContext null
            val reads = app.evmReadsFor(vault.session)
            val reader = ApprovalReader(
                reads = reads,
                registry = registry,
                prepare = { signer, from, host, call ->
                    SiteTransactions.prepare(reads, registry, signer.chain, from, host, signer.accountIndex, signer.fingerprint, call)
                },
                ownPendingWarning = { ownPendingOf(it, vault.session) },
            )
            val name = account.name ?: autoAccountName(wallet.autoNameBase, account.index)
            val draft = reader.read(request, ApprovalSigner(chain, name, account.index, wallet.fingerprint, wallet.mayAddSignatureKeys)) ?: return@withContext null
            val broadcast = if (request is SiteRequest.SendTransaction) broadcasterOf(vault, wallet.id, reads, UUID.randomUUID().toString()) else null
            approvalJob(app, request, draft, name, account.address, chain.name, broadcast)
        }
    }
}

/** Sends the signed bytes of an approve call that the site asked Lumio to send, as the transaction path does, with the attempts of [vault]. */
private fun broadcasterOf(vault: LumioVault, walletId: String, reads: EvmReads, sendId: String): suspend (SiteTransaction, ByteArray) -> String =
    { transaction, raw ->
        withContext(Dispatchers.IO) { broadcastSiteTransaction(vault.session, walletId, reads, vault.attempts, transaction, raw, sendId) }
    }

private fun approvalJob(
    app: LumioApp,
    request: SiteRequest.Signing,
    draft: ApprovalDraft,
    account: String,
    accountAddress: String,
    network: String,
    broadcast: (suspend (SiteTransaction, ByteArray) -> String)?,
): SiteSignJob {
    val approval = draft.approval
    val token = app.registry.token(approval.chainId, approval.tokenContract)
    val icon = tokenIcon(token, null, (approval.token as? ApprovalToken.Named)?.symbol.orEmpty())
    val host = request.origin.shown
    val facts = approvalFactsOf(approval, host, account, accountAddress, network, app.defaultTokens, icon, ZoneId.systemDefault())
    // The transaction and signed bytes of the choice that is signed, for its send.
    var signed: Pair<SiteTransaction, ByteArray>? = null
    return SiteSignJob(
        origin = request.origin,
        request = draft.request,
        answer = { signature ->
            if (broadcast != null) draft.choice.transaction?.let { signed = it to it.signedTransaction(signature) }
            draft.answer(signature)
        },
        send = broadcast?.let { send -> SiteBroadcast(network) { checkNotNull(signed).let { (transaction, raw) -> send(transaction, raw) } } },
        sheet = { show, refuse -> ApprovalSheet(draft, facts, show, refuse, markOf(host)) },
    )
}
