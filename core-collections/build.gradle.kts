import java.util.Properties

plugins {
    id("ipfsmedia.android.library")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

/** Blank means "use the public default in EvmEndpoints", not "disabled". */
fun endpointField(key: String) = "\"${localProps.getProperty(key, "")}\""

android {
    namespace = "haven.mobile.core.collections"

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        // One RPC and one NFT indexer per chain Haven-AOL can evaluate a gate on (see core-domain HavenChain).
        // Overrides only: the defaults are the same public endpoints haven-dapp uses, so access
        // checking works out of the box rather than hinging on a single config key.
        buildConfigField("String", "RPC_ETHEREUM", endpointField("evm.rpc.ethereum"))
        buildConfigField("String", "RPC_BASE", endpointField("evm.rpc.base"))
        buildConfigField("String", "RPC_ARBITRUM", endpointField("evm.rpc.arbitrum"))
        buildConfigField("String", "RPC_OPTIMISM", endpointField("evm.rpc.optimism"))
        buildConfigField("String", "RPC_SEPOLIA", endpointField("evm.rpc.sepolia"))
        buildConfigField("String", "NFT_ETHEREUM", endpointField("evm.nft.ethereum"))
        buildConfigField("String", "NFT_BASE", endpointField("evm.nft.base"))
        buildConfigField("String", "NFT_ARBITRUM", endpointField("evm.nft.arbitrum"))
        buildConfigField("String", "NFT_OPTIMISM", endpointField("evm.nft.optimism"))
        buildConfigField("String", "NFT_SEPOLIA", endpointField("evm.nft.sepolia"))
    }
}

dependencies {
    implementation(project(":core-domain"))
    implementation(project(":core-arkiv"))
    implementation(project(":core-wallet"))
    implementation(libs.kotlinx.coroutines)
    implementation(libs.okhttp)
    implementation("com.google.dagger:hilt-android:2.61")
    ksp("com.google.dagger:hilt-compiler:2.61")
}
