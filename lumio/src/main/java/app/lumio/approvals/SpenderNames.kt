package app.lumio.approvals

import app.lensly.app.plainNameOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The spenders Lumio names from its bundled list `assets/approvals/spenders.json` (#2762 D3). The list is hand-made: each line holds a network,
 * an address, the name shown for it as stored, the page the address was copied from, and the SHA-256 of the code the address held then.
 * tools/spender-names/check_code.py checks every line on chain each night (job spender-names of nightly.yml). A name an address book gives the
 * same address wins over the list's (`ApprovalsSetup.spenderName`).
 */
object SpenderNames {
    /** One line of the list. */
    @Serializable
    data class Line(val chainId: Long, val address: String, val name: String, val source: String, val codeSha256: String)

    @Serializable
    private class ListFile(val spenders: List<Line>)

    private val json = Json { ignoreUnknownKeys = true }
    private val ADDRESS = Regex("0x[0-9a-f]{40}")

    /** The lines of a list file. Throws SerializationException for a file that does not parse. */
    fun lines(text: String): List<Line> = json.decodeFromString(ListFile.serializer(), text).spenders

    /**
     * The names of a list file by chain ID and lower-case address. Throws IllegalArgumentException for an address that is not lower-case hex, a
     * blank name, a name that is not plain text (`plainNameOf`), or a network and address listed twice, so a list the lookup would read wrong never ships quietly.
     */
    fun parse(text: String): Map<Pair<Long, String>, String> {
        val names = LinkedHashMap<Pair<Long, String>, String>()
        for (line in lines(text)) {
            require(ADDRESS.matches(line.address)) { "Spender list: ${line.address} is not a lower-case address" }
            require(line.name.isNotBlank()) { "Spender list: ${line.address} on ${line.chainId} has no name" }
            require(plainNameOf(line.name) == line.name) { "Spender list: ${line.address} on ${line.chainId} has a name that is not plain text" }
            require(names.put(line.chainId to line.address, line.name) == null) { "Spender list: ${line.address} on ${line.chainId} is listed twice" }
        }
        return names
    }
}
