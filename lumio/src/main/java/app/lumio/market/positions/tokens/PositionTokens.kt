package app.lumio.market.positions.tokens

/** A token whose balance is a position in an app: its [symbol], its contract or mint [id], and the [decimals] of its amounts. */
internal data class PositionToken(val symbol: String, val id: String, val decimals: Int)

/**
 * The position tokens of each app, on Ethereum mainnet and Solana mainnet. Each contract and mint is the one its issuer publishes (the source is
 * named beside it). Symbol and decimals were read from the chain on 2026-12-14.
 */
internal object PositionTokens {
    /** https://docs.lido.fi/deployed-contracts/ */
    val LIDO = listOf(
        PositionToken("stETH", "0xae7ab96520DE3A18E5e111B5EaAb095312D7fE84", 18),
        PositionToken("wstETH", "0x7f39C581F595B53c5cb19bD0b3f8dA6c935E2Ca0", 18),
    )

    /** https://etherfi.gitbook.io/etherfi/contracts-and-integrations/deployed-contracts */
    val ETHERFI = listOf(
        PositionToken("eETH", "0x35fA164735182de50811E8e2E824cFb9B6118ac2", 18),
        PositionToken("weETH", "0xCd5fE23C85820F7B72D0926FC9b05b43E359b7ee", 18),
    )

    /** https://docs.rocketpool.net/protocol/contracts-integrations, "Token Contracts" */
    val ROCKET_POOL = listOf(PositionToken("rETH", "0xae78736Cd615f374D3085123A210448E74Fc6393", 18))

    /** https://docs.ethena.fi/solution-design/key-addresses */
    val ETHENA = listOf(PositionToken("sUSDe", "0x9D39A5DE30e57443BfF2A8307A4256c8797A3497", 18))

    /** https://docs.ondo.finance/addresses */
    val ONDO = listOf(
        PositionToken("USDY", "0x96F6eF951840721AdBF46Ac996b59E0235CB985C", 18),
        PositionToken("OUSG", "0x1B19C19393e2d034D8Ff31ff34c81252FcBbee92", 18),
    )

    /** https://www.jito.network/docs/jitosol/jitosol-liquid-staking/security/deployed-programs/ */
    val JITO = listOf(PositionToken("JitoSOL", "J1toso1uCk3RLmjorhTtrVwY9HJ7X8V9yYac6Y7kGCPn", 9))

    /** https://docs.marinade.finance/developers/contract-addresses */
    val MARINADE = listOf(PositionToken("mSOL", "mSoLzYCxHdYgdzU16g5QSh3i5K3z3KZK7ytfqcJm7So", 9))
}
