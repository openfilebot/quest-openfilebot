package haven.mobile.core.collections

import haven.mobile.core.domain.HavenChain
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where to read balances, and which NFTs an address holds, per chain.
 *
 * Defaults are the same public endpoints `haven-dapp` uses (`lib/nft.ts`) — no account, no API key, no
 * per-user registration. That matters for two reasons: a fresh clone can answer "can I open this?"
 * without configuration, and the alternative (leaving it unset) makes the whole reading path depend on
 * a single config key.
 *
 * Each is overridable in `local.properties`, which is the escape hatch for anyone who would rather not
 * send wallet addresses to publicnode — worth knowing, because a balance query does reveal which
 * address is asking about which contract.
 */
@Singleton
class EvmEndpoints @Inject constructor() {

    fun rpcUrl(chain: HavenChain): String {
        val configured = when (chain) {
            HavenChain.ETH_MAINNET -> BuildConfig.RPC_ETHEREUM
            HavenChain.BASE_MAINNET -> BuildConfig.RPC_BASE
            HavenChain.ARBITRUM_ONE -> BuildConfig.RPC_ARBITRUM
            HavenChain.OPTIMISM_MAINNET -> BuildConfig.RPC_OPTIMISM
            HavenChain.ETH_SEPOLIA -> BuildConfig.RPC_SEPOLIA
        }
        return configured.ifBlank { defaultRpcUrl(chain) }
    }

    /** A Blockscout-shaped indexer. An override may carry its key as a query, `?apikey=…`. */
    fun nftUrl(chain: HavenChain): String {
        val configured = when (chain) {
            HavenChain.ETH_MAINNET -> BuildConfig.NFT_ETHEREUM
            HavenChain.BASE_MAINNET -> BuildConfig.NFT_BASE
            HavenChain.ARBITRUM_ONE -> BuildConfig.NFT_ARBITRUM
            HavenChain.OPTIMISM_MAINNET -> BuildConfig.NFT_OPTIMISM
            HavenChain.ETH_SEPOLIA -> BuildConfig.NFT_SEPOLIA
        }
        return configured.ifBlank { defaultNftUrl(chain) }
    }

    private fun defaultNftUrl(chain: HavenChain): String = when (chain) {
        HavenChain.ETH_MAINNET -> "https://eth.blockscout.com"
        HavenChain.BASE_MAINNET -> "https://base.blockscout.com"
        HavenChain.ARBITRUM_ONE -> "https://arbitrum.blockscout.com"
        // Optimism's own explorer turns apps away; this one asks for a free key.
        HavenChain.OPTIMISM_MAINNET -> "https://api.blockscout.com/10"
        HavenChain.ETH_SEPOLIA -> "https://eth-sepolia.blockscout.com"
    }

    private fun defaultRpcUrl(chain: HavenChain): String = when (chain) {
        HavenChain.ETH_MAINNET -> "https://ethereum-rpc.publicnode.com"
        HavenChain.BASE_MAINNET -> "https://base-rpc.publicnode.com"
        HavenChain.ARBITRUM_ONE -> "https://arbitrum-one-rpc.publicnode.com"
        HavenChain.OPTIMISM_MAINNET -> "https://optimism-rpc.publicnode.com"
        HavenChain.ETH_SEPOLIA -> "https://ethereum-sepolia-rpc.publicnode.com"
    }
}
