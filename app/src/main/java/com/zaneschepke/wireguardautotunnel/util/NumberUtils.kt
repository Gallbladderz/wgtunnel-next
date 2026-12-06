package com.zaneschepke.wireguardautotunnel.util

object NumberUtils {

    fun generateRandomTunnelName(): String {
        return "tunnel${randomFive()}"
    }

    private fun randomFive(): Int {
        return (Math.random() * 100000).toInt()
    }
}
