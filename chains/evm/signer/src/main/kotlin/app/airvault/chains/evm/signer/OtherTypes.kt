package app.airvault.chains.evm.signer

import app.airvault.core.model.Danger
import app.airvault.core.model.Warning
import app.lensly.core.registry.Grant
import app.lensly.core.registry.OffChainDomain

private const val CODE_OTHER_TYPE = "evm.typed.other-type"

private const val ACK_BUILDER = "I understand this lets another account take fees from this account."
private const val BUILDER_TEXT = "This lets another account take fees from this account. Lensly cannot show what the fees cover, so check who asked " +
    "for the signature before you sign."
private const val ACK_MIGRATION = "I understand this may move assets out of this account."
private const val MIGRATION_TEXT = "This may move assets out of this account. Lensly cannot show where they go, so check who asked for the " +
    "signature before you sign."
private fun ackUnknown(label: String) = "I understand Lensly cannot tell what this $label message does."
private fun unknownText(label: String) = "Lensly does not know this kind of $label message, so it cannot tell what it does. Check who asked for the " +
    "signature before you sign."

/**
 * The warning of a typed message on a domain that [domain] names but whose primary type [primaryType] the product does not label, or null. The
 * field layouts of these types are not settled, so the review cannot explain them: those that grant control or move assets are a DANGER, and
 * any other is a CAUTION. An ApproveAgent or UpdateAgent is the DANGER of the agent approval that the review gives it on every domain, so it adds none here.
 */
internal fun otherTypeWarning(domain: OffChainDomain?, primaryType: String): Warning? {
    val bare = primaryType.substringAfterLast(':')
    if (domain == null || !domain.warnsOtherTypes || primaryType in domain.primaryTypes || bare in AGENT_GRANT_TYPES) return null
    // A namespace prefix does not hide a grant: the type is read by its bare name, as in EvmReview.actionWarning.
    return when (domain.grantTypes[bare]) {
        Grant.AGENT -> Warning(Danger.DANGER, CODE_OTHER_TYPE, APPROVE_AGENT_TEXT, acknowledge = ACK_APPROVE_AGENT)
        Grant.BUILDER -> Warning(Danger.DANGER, CODE_OTHER_TYPE, BUILDER_TEXT, acknowledge = ACK_BUILDER)
        Grant.ASSET_MIGRATION -> Warning(Danger.DANGER, CODE_OTHER_TYPE, MIGRATION_TEXT, acknowledge = ACK_MIGRATION)
        null -> Warning(Danger.CAUTION, CODE_OTHER_TYPE, unknownText(domain.label), acknowledge = ackUnknown(domain.label))
    }
}
