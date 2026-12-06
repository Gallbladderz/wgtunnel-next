package com.zaneschepke.wireguardautotunnel.data.repository

import com.zaneschepke.wireguardautotunnel.data.entity.Asset

internal object ApkAssetSelector {
    private val abiSuffixes =
        mapOf(
            "arm64-v8a" to "arm64",
            "armeabi-v7a" to "armv7",
            "x86_64" to "x64",
            "x86" to "x86",
        )

    fun select(assets: List<Asset>, version: String, supportedAbis: List<String>): Asset? {
        val base = "wgtunnel-next-v$version"
        val byName = assets.associateBy { it.name }
        return supportedAbis.firstNotNullOfOrNull { abi ->
            val suffix = abiSuffixes[abi] ?: return@firstNotNullOfOrNull null
            byName["$base-$suffix.apk"]
        } ?: byName["$base.apk"]
    }
}
