package com.comicshelf.app.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

class LlmGatewayTest {
    @Test fun resolvesLanBaseHttpsProxyPrefixAndExistingChatEndpoint() {
        val lan = LlmEndpoints.parse("192.168.1.20:4000")
        assertEquals("http://192.168.1.20:4000/v1/models", lan.models.toString())
        assertEquals("http://192.168.1.20:4000/v1/chat/completions", lan.chat.toString())
        val proxy = LlmEndpoints.parse("https://llm.example/gateway/v1/")
        assertEquals("https://llm.example/gateway/v1/models", proxy.models.toString())
        assertEquals("https://llm.example/gateway/v1/chat/completions", proxy.chat.toString())
        val old = LlmEndpoints.parse("http://localhost:4000/chat/completions")
        assertEquals("http://localhost:4000/chat/completions", old.chat.toString())
        assertEquals("http://localhost:4000/models", old.models.toString())
        assertNull(LlmEndpoints.parse("http://host/custom-completion").models)
    }

    @Test fun modelListUsesGetAndBearerTokenWithoutCallingChat() {
        val response = """{"data":[{"id":"local/translator"}]}"""
        ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 8000
            val peer = FutureTask {
                repeat(2) {
                    server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        val method = input.readLine().substringBeforeLast(' ')
                        val headers = generateSequence { input.readLine()?.takeUnless(String::isEmpty) }.toList()
                        assertEquals("GET /v1/models", method)
                        val allowed = headers.any { it.equals("Authorization: Bearer test-only", ignoreCase = true) }
                        val bytes = if (allowed) response else ""
                        val status = if (allowed) "200 OK" else "401 Unauthorized"
                        val wire = "HTTP/1.1 $status\r\nContent-Length: ${bytes.length}\r\nConnection: close\r\n\r\n$bytes"
                        socket.getOutputStream().write(wire.toByteArray())
                    }
                }
            }
            Thread(peer).apply { isDaemon = true; start() }
            val endpoint = LlmEndpoints.parse("http://127.0.0.1:${server.localPort}/v1").models!!
            assertEquals(response, LlmGateway.request(endpoint, "test-only"))
            assertThrows(IOException::class.java) { LlmGateway.request(endpoint, "wrong-test-key") }
            peer.get(8, TimeUnit.SECONDS)
        }
    }
}
