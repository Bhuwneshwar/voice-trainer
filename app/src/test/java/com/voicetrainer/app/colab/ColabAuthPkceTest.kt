package com.voicetrainer.app.colab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColabAuthPkceTest {

    @Test
    fun pkceChallengeMatchesRfc7636Vector() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expectedChallenge, ColabOAuthHelper.computeS256Challenge(verifier))
    }

    @Test
    fun buildAuthorizationUrlAndParseCallbackQueryAndUrl() {
        val url = ColabOAuthHelper.buildAuthorizationUrl(
            clientId = "my-client-id.apps.googleusercontent.com",
            redirectUri = "http://127.0.0.1:43210/callback",
            codeChallenge = "abc123",
            state = "st-9"
        )
        assertTrue(url.startsWith(ColabOAuthHelper.GOOGLE_AUTH_ENDPOINT))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("colaboratory"))
        assertTrue(url.contains("access_type=offline"))

        val params = ColabOAuthHelper.parseLoopbackQuery(
            "GET /callback?code=4%2F0AY0e-g&state=st-9 HTTP/1.1"
        )
        assertEquals("4/0AY0e-g", params["code"])
        assertEquals("st-9", params["state"])

        val fromFull = ColabOAuthHelper.parseCallbackUrl(
            "http://127.0.0.1:34543/callback?state=abc&code=4/0Abc123&scope=openid"
        )
        assertEquals("abc", fromFull["state"])
        assertEquals("4/0Abc123", fromFull["code"])

        assertTrue(ColabOAuthHelper.isCallbackRequestLine("GET /callback?code=123 HTTP/1.1"))
        assertFalse(ColabOAuthHelper.isCallbackRequestLine("GET /favicon.ico HTTP/1.1"))
        assertFalse(ColabOAuthHelper.isCallbackRequestLine(""))

        val fromFragment = ColabOAuthHelper.parseCallbackUrl(
            "http://127.0.0.1:36091/callback?state=xyz&code=4/0Test#ignore"
        )
        assertEquals("4/0Test", fromFragment["code"])
        assertEquals("xyz", fromFragment["state"])

        val pending = PendingPkceState(
            redirectUri = "http://127.0.0.1:36091/callback",
            verifier = "verifier",
            state = "abcdef123456",
            clientId = "cid",
            clientSecret = ""
        )
        assertEquals("abcdef", pending.flowId)
    }

    @Test
    fun parsesInstalledAndWebClientSecretJson() {
        val installedJson = """
            {"installed":{"client_id":"123.apps.googleusercontent.com","client_secret":"GOCSPX-demo"}}
        """.trimIndent()
        val (cid1, sec1) = ColabOAuthHelper.parseClientSecretJson(installedJson)
        assertEquals("123.apps.googleusercontent.com", cid1)
        assertEquals("GOCSPX-demo", sec1)

        val webJson = """
            {"web":{"client_id":"456.apps.googleusercontent.com","client_secret":"GOCSPX-web"}}
        """.trimIndent()
        val (cid2, sec2) = ColabOAuthHelper.parseClientSecretJson(webJson)
        assertEquals("456.apps.googleusercontent.com", cid2)
        assertEquals("GOCSPX-web", sec2)

        assertTrue(runCatching { ColabOAuthHelper.parseClientSecretJson("{}") }.isFailure)
        assertEquals("https://demo.netlify.app", ColabOAuthHelper.normalizeBackendUrl(" https://demo.netlify.app/ "))
        assertTrue(runCatching { ColabOAuthHelper.normalizeBackendUrl("http://insecure.example") }.isFailure)
    }
}
