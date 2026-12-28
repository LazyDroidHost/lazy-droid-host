package io.github.lazydroidhost.app.tunnel

import io.github.lazydroidhost.app.HostSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class TunnelTokenTest {
    private fun encode(json: String) = Base64.getEncoder().encodeToString(json.toByteArray())
    private val token = encode("""{"a":"account","t":"tunnel-id","s":"c2VjcmV0c2VjcmV0"}""")

    @Test fun `finds the token in what Cloudflare lets you copy`() {
        listOf(
            token, " $token\n", "cloudflared service install $token", "sudo cloudflared service install $token",
            "docker run cloudflare/cloudflared:latest tunnel --no-autoupdate run --token $token",
        ).forEach { assertEquals(it, token, TunnelToken.find(it)) }
    }

    @Test fun `refuses half a token and other things`() {
        listOf(
            "", "hello", token.dropLast(12), encode("""{"a":"account"}"""), encode("""{"a":"","t":"x","s":"y"}"""),
            "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.sig",
        ).forEach { assertNull(it, TunnelToken.find(it)) }
    }

    @Test fun `stays out of logs`() {
        assertFalse(TunnelTarget.OwnDomain(token).toString().contains(token))
        assertFalse(HostSettings(tunnelToken = token).toString().contains(token))
    }
}
