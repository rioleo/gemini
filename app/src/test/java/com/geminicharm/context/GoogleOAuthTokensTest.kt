package com.geminicharm.context

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleOAuthTokensTest {

    @Test
    fun accessTokenWithZeroOrPastExpiryIsNotFresh() {
        val unknownExpiry = GoogleOAuthTokens(accessToken = "sample-access-token", expiresAtMs = 0L)
        assertFalse("Zero expiry must trigger refresh instead of assuming eternally valid", unknownExpiry.isAccessTokenFresh)

        val expired = GoogleOAuthTokens(
            accessToken = "sample-access-token",
            expiresAtMs = System.currentTimeMillis() - 60_000L
        )
        assertFalse("Past expiry must not be considered fresh", expired.isAccessTokenFresh)

        val aboutToExpire = GoogleOAuthTokens(
            accessToken = "sample-access-token",
            expiresAtMs = System.currentTimeMillis() + 30_000L
        )
        assertFalse("Token expiring within 120s safety margin must refresh", aboutToExpire.isAccessTokenFresh)

        val fresh = GoogleOAuthTokens(
            accessToken = "sample-access-token",
            expiresAtMs = System.currentTimeMillis() + 1_800_000L
        )
        assertTrue("Token valid for 30 minutes should be fresh", fresh.isAccessTokenFresh)
    }
}
