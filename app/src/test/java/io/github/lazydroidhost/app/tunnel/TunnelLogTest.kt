package io.github.lazydroidhost.app.tunnel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The log lines are in the format of cloudflared 2026.12.2, produced with its own logger. */
class TunnelLogTest {
    private val at = "2026-12-27T21:14:13+08:00"

    @Test fun `follows the connections`() {
        assertEquals(LogEvent.Registered(2), TunnelLog.parse("$at INF Registered tunnel connection connIndex=2 connection=0a1b event=0 ip=198.41.200.13 location=sin01 protocol=quic"))
        assertEquals(LogEvent.Dropped(1), TunnelLog.parse("$at ERR Connection terminated error=\"timeout\" connIndex=1"))
        assertEquals(LogEvent.Dropped(0), TunnelLog.parse("$at INF Unregistered tunnel connection connIndex=0 event=0 ip=1.2.3.4"))
        assertEquals(LogEvent.Dropped(3), TunnelLog.parse("$at INF Retrying connection in up to 4s connIndex=3 event=0"))
    }

    @Test fun `finds the temporary address`() {
        assertEquals(
            LogEvent.TemporaryUrl("https://blue-river-test-1234.trycloudflare.com"),
            TunnelLog.parse("$at INF |  https://blue-river-test-1234.trycloudflare.com                    |"),
        )
        assertNull(TunnelLog.parse("$at INF Requesting new quick Tunnel on https://api.trycloudflare.com..."))
    }

    @Test fun `reads the routes set up in Cloudflare`() {
        val line = at + """ INF Updated to new configuration config="{\"ingress\":[{\"hostname\":\"www.example.com\",\"originRequest\":{},\"service\":\"http://localhost:8090\"},{\"hostname\":\"api.example.com\",\"path\":\"^/x\\\\.y\",\"service\":\"http://localhost:9000\"},{\"service\":\"http_status:404\"}],\"warp-routing\":{\"enabled\":false}}" version=3"""
        assertEquals(
            LogEvent.Routes(
                listOf(
                    Route("www.example.com", "", "http://localhost:8090"),
                    Route("api.example.com", "^/x\\.y", "http://localhost:9000"),
                ),
            ),
            TunnelLog.parse(line),
        )
        assertNull(TunnelLog.parse("$at INF Updated to new configuration config=\"{broken\" version=3"))
    }

    @Test fun `reports errors, wherever their text is`() {
        assertEquals(LogEvent.Error("Provided Tunnel token is not valid."), TunnelLog.parse("$at ERR Provided Tunnel token is not valid."))
        assertEquals(
            LogEvent.Error("Unable to reach the origin service: dial tcp 127.0.0.1:8080: connect: connection refused"),
            TunnelLog.parse("$at ERR  error=\"Unable to reach the origin service: dial tcp 127.0.0.1:8080: connect: connection refused\" connIndex=1 event=1 originService=http://localhost:8080"),
        )
        assertEquals(
            LogEvent.Error("Register tunnel error from server side: too many requests"),
            TunnelLog.parse("$at ERR Register tunnel error from server side error=\"too many requests\" connIndex=0 event=0 ip=1.2.3.4"),
        )
        listOf("Failed to get tunnel", "Unauthorized: Invalid tunnel secret").forEach {
            assertEquals(LogEvent.Error(TunnelLog.TOKEN_REJECTED), TunnelLog.parse("$at ERR Register tunnel error from server side error=\"$it\" connIndex=0 event=0 ip=1.2.3.4"))
        }
        assertNull(TunnelLog.parse("$at ERR Failed to fetch features, default to disable error=\"lookup cfd-features.argotunnel.com on [::1]:53: connection refused\""))
        assertNull(TunnelLog.parse("$at INF Starting tunnel tunnelID=abc"))
    }

    @Test fun `explains a network that blocks temporary addresses`() {
        val start = "failed to request quick Tunnel: Post \"https://api.trycloudflare.com/tunnel\": dial tcp"
        assertEquals(LogEvent.Error(TunnelLog.TEMPORARY_BLOCKED), TunnelLog.parse("$start 0.0.0.0:443: connect: connection refused"))
        assertEquals(LogEvent.Error(TunnelLog.TEMPORARY_BLOCKED), TunnelLog.parse("$start: lookup api.trycloudflare.com: no such host"))
        assertTrue((TunnelLog.parse("$start 104.16.230.132:443: i/o timeout") as LogEvent.Error).message.contains("i/o timeout"))
    }

    @Test fun `waits longer after each failure, up to a minute`() {
        assertEquals(listOf(2L, 2L, 4L, 8L, 16L, 32L, 60L, 60L), (0..7).map { restartDelayMillis(it) / 1000 })
    }

    @Test fun `knows which routes lead to this app`() {
        listOf("http://localhost:8090", "http://127.0.0.1:8090", "http://localhost:8090/")
            .forEach { assertTrue(it, Route(service = it).leadsTo(8090)) }
        listOf("http://localhost:8080", "http://localhost", "https://localhost:8090", "http://192.168.1.5:8090", "http_status:404", "tcp://localhost:8090", "")
            .forEach { assertFalse(it, Route(service = it).leadsTo(8090)) }
    }

    @Test fun `shows the address, or what is wrong with the routes`() {
        val own = TunnelTarget(8090, "token")
        val api = Route("api.example.com", "^/x", "http://localhost:8090")
        val www = Route("www.example.com", "", "http://localhost:8090")
        assertEquals(TunnelState.Connected("https://www.example.com"), connectedState(own, null, listOf(api, www)))
        assertEquals(TunnelState.Connected("https://api.example.com"), connectedState(own, null, listOf(api)))
        assertEquals(TunnelState.Connected(null), connectedState(own, null, listOf(Route("*.example.com", "", "http://localhost:8090"))))
        assertTrue(connectedState(own, null, listOf(Route("a.example.com", "", "http://localhost:8080"))).warning!!.contains("http://localhost:8080, which"))
        assertEquals(TunnelState.Connected(null, needsRoute = true), connectedState(own, null, emptyList()))
        assertEquals(TunnelState.Connected(null, needsRoute = true), connectedState(own, null, null))
        assertEquals(TunnelState.Connected("https://x.trycloudflare.com"), connectedState(TunnelTarget(8090, null), "https://x.trycloudflare.com", null))
    }

    @Test fun `alternates Cloudflare's regions, IPv4 first`() {
        fun ip(text: String) = java.net.InetAddress.getByName(text)
        assertEquals(
            listOf("198.41.192.7:7844", "198.41.200.13:7844", "198.41.192.27:7844", "[2606:4700:a0:0:0:0:0:1]:7844"),
            EdgeAddresses.interleave(listOf(ip("2606:4700:a0::1"), ip("198.41.192.7"), ip("198.41.192.27")), listOf(ip("198.41.200.13"))),
        )
    }
}
