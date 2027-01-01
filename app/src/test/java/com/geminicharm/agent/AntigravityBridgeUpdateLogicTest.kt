package com.geminicharm.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AntigravityBridgeUpdateLogicTest {

    @Test
    fun returnsFalseWhenBridgeNotOkOrApkUnavailable() {
        assertFalse(
            AntigravityBridgeClient.isNewerApkAvailable(
                health = BridgeHealth(ok = false, antigravityConnected = false, apkAvailable = true, message = "down", apkUpdatedMs = 200_000L),
                installedLastUpdateMs = 100_000L,
                installedSha256 = "abc"
            )
        )
        assertFalse(
            AntigravityBridgeClient.isNewerApkAvailable(
                health = BridgeHealth(ok = true, antigravityConnected = true, apkAvailable = false, message = "ok", apkUpdatedMs = 200_000L),
                installedLastUpdateMs = 100_000L,
                installedSha256 = "abc"
            )
        )
    }

    @Test
    fun returnsFalseWhenSha256MatchesInstalledApk() {
        val health = BridgeHealth(
            ok = true,
            antigravityConnected = true,
            apkAvailable = true,
            message = "ok",
            apkUpdatedMs = 500_000L,
            apkSha256 = "deadbeef1234"
        )
        assertFalse(
            AntigravityBridgeClient.isNewerApkAvailable(
                health = health,
                installedLastUpdateMs = 100_000L,
                installedSha256 = "DEADBEEF1234"
            )
        )
    }

    @Test
    fun returnsTrueWhenSha256DiffersAndTimestampIsNewerOrWithinSkew() {
        val newerHealth = BridgeHealth(
            ok = true,
            antigravityConnected = true,
            apkAvailable = true,
            message = "ok",
            apkUpdatedMs = 200_000L,
            apkSha256 = "newsha"
        )
        assertTrue(
            AntigravityBridgeClient.isNewerApkAvailable(
                health = newerHealth,
                installedLastUpdateMs = 100_000L,
                installedSha256 = "oldsha"
            )
        )

        // Within 10s host/phone clock skew
        val skewHealth = newerHealth.copy(apkUpdatedMs = 95_000L)
        assertTrue(
            AntigravityBridgeClient.isNewerApkAvailable(
                health = skewHealth,
                installedLastUpdateMs = 100_000L,
                installedSha256 = "oldsha"
            )
        )

        // Clearly older build on host (should not downgrade)
        val staleHealth = newerHealth.copy(apkUpdatedMs = 50_000L)
        assertFalse(
            AntigravityBridgeClient.isNewerApkAvailable(
                health = staleHealth,
                installedLastUpdateMs = 100_000L,
                installedSha256 = "oldsha"
            )
        )
    }

    @Test
    fun fallsBackToMtimeComparisonWhenBridgeOmitsSha256() {
        val healthNoSha = BridgeHealth(
            ok = true,
            antigravityConnected = true,
            apkAvailable = true,
            message = "ok",
            apkUpdatedMs = 200_000L,
            apkSha256 = ""
        )
        assertTrue(
            AntigravityBridgeClient.isNewerApkAvailable(
                health = healthNoSha,
                installedLastUpdateMs = 100_000L,
                installedSha256 = "installed"
            )
        )
        assertFalse(
            AntigravityBridgeClient.isNewerApkAvailable(
                health = healthNoSha.copy(apkUpdatedMs = 100_000L),
                installedLastUpdateMs = 100_000L,
                installedSha256 = "installed"
            )
        )
    }

    @Test
    fun httpsBridgeNeverFallsBackToLoopbackAndRejectsRemoteCleartext() {
        assertEquals(
            listOf("https://my-host.tail1234.ts.net"),
            AntigravityBridgeClient.resolveCandidateBaseUrls("https://my-host.tail1234.ts.net/")
        )
        assertEquals(
            emptyList<String>(),
            AntigravityBridgeClient.resolveCandidateBaseUrls("http://evil.example.com:8787")
        )
        assertEquals(
            listOf("http://127.0.0.1:8787"),
            AntigravityBridgeClient.resolveCandidateBaseUrls("")
        )
        assertEquals(
            listOf("http://127.0.0.1:8787"),
            AntigravityBridgeClient.resolveCandidateBaseUrls("http://127.0.0.1:8787/")
        )
    }
}
