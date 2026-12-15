package app.lumio

import app.lensly.app.autoAccountName
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmSettingsStore
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.SiteSignJob
import app.lumio.market.sign.approval.ApprovalDraft
import app.lumio.market.sign.approval.ApprovalReader
import app.lumio.market.sign.approval.ApprovalSigner
import app.lumio.market.sign.approval.ApprovalToken
import app.lumio.market.sign.transaction.SiteTransactions
import app.lumio.market.sign.transaction.lenslyRegistry
import app.lumio.pair.PairedWallets
import app.lumio.ui.home.tokenIcon
import app.lumio.ui.market.ApprovalSheet
import app.lumio.ui.market.approvalFactsOf
import app.lumio.ui.market.markOf
import java.time.ZoneId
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
                ownPendingWarning = { it.ownPendingWarning(vault.session) },
            )
            val name = account.name ?: autoAccountName(wallet.autoNameBase, account.index)
            val draft = reader.read(request, ApprovalSigner(chain, name, account.index, wallet.fingerprint)) ?: return@withContext null
            approvalJob(app, request, draft, name, chain.name)
        }
    }
}

private fun approvalJob(app: LumioApp, request: SiteRequest.Signing, draft: ApprovalDraft, account: String, network: String): SiteSignJob {
    val approval = draft.approval
    val token = app.registry.token(approval.chainId, approval.tokenContract)
    val icon = tokenIcon(token, null, (approval.token as? ApprovalToken.Named)?.symbol.orEmpty())
    val host = request.origin.shown
    val facts = approvalFactsOf(approval, host, account, network, app.defaultTokens, icon, ZoneId.systemDefault())
    return SiteSignJob(
        origin = request.origin,
        request = draft.request,
        answer = draft::answer,
        sheet = { show, refuse -> ApprovalSheet(draft, facts, show, refuse, markOf(host)) },
    )
}
