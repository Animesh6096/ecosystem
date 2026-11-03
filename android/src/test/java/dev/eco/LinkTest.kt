package dev.eco

import java.net.URI
import java.net.URLDecoder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeNotNull
import org.junit.Test

// Interop test against the running Mac app: ECO_PAIR=<uri from `Eco --pair`> ECO_PORT=<bonjour port> gradle test
class LinkTest {
    @Test fun pairReconnectReject() {
        val uri = System.getenv("ECO_PAIR"); assumeNotNull(uri)
        val port = System.getenv("ECO_PORT").toInt()
        val q = URI(uri).rawQuery.split("&").associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }
        val me = ecKey()
        fun hello(l: Link) = l.run { send(JSONObject().put("t", "info").put("name", "JVM test")); recv().getString("t") }

        Link("127.0.0.1", port, me, "JVM test", q["k"]!!, q["t"]!!.unb64()).use { assertEquals("info", hello(it)); it.send(JSONObject().put("t", "ping")) }
        Link("127.0.0.1", port, me, "JVM test", q["k"]!!, null).use { assertEquals("info", hello(it)); it.send(JSONObject().put("t", "hb")); assertEquals("hb", it.recv().getString("t")) }
        assertThrows(Exception::class.java) { Link("127.0.0.1", port, ecKey(), "Intruder", q["k"]!!, null).use { hello(it) } }
    }
}
