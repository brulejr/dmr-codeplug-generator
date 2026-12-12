/*
 * Copyright (c) 2026 Jon Brule (KC1ZDJ) <brulejr@gmail.com>
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package io.brulejr.ingest

import com.sun.net.httpserver.HttpServer
import io.brulejr.pluginapi.source.SourceHttpException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.time.Duration

class FeedHttpTest {
    private var seenAgent: String? = null
    private var seenAccept: String? = null

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/ok") { exchange ->
            seenAgent = exchange.requestHeaders.getFirst("User-Agent")
            seenAccept = exchange.requestHeaders.getFirst("Accept")
            val body = "hello".toByteArray()
            exchange.responseHeaders.add("X-Feed", "yes")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        createContext("/busy") { exchange ->
            exchange.responseHeaders.add("Retry-After", "120")
            exchange.sendResponseHeaders(429, -1)
            exchange.close()
        }
        createContext("/missing") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        start()
    }

    private val http = FeedHttp(
        FeedHttp.client(Duration.ofSeconds(2), HttpClient.Redirect.NORMAL),
        FeedHttp.client(Duration.ofSeconds(2), HttpClient.Redirect.NEVER),
        "dmr-codeplug-generator/test (+https://example.test)",
        Duration.ofSeconds(5),
    )

    private fun uri(path: String) = URI("http://127.0.0.1:${server.address.port}$path")

    @AfterEach
    fun stop() = server.stop(0)

    @Test
    fun `a successful answer is returned with the application's User-Agent`() {
        http.get(uri("/ok"), mapOf("Accept" to "text/csv", "User-Agent" to "something else")).use { response ->
            response.status shouldBe 200
            response.header("X-Feed") shouldBe "yes"
            response.body.readAllBytes().toString(Charsets.UTF_8) shouldBe "hello"
        }
        seenAgent shouldBe "dmr-codeplug-generator/test (+https://example.test)"
        seenAccept shouldBe "text/csv"
    }

    @Test
    fun `an error status throws with the reason and is not retried`() {
        val busy = shouldThrow<SourceHttpException> { http.get(uri("/busy"), emptyMap()) }
        busy.status shouldBe 429
        busy.message!! shouldContain "retry after 120"
        shouldThrow<SourceHttpException> { http.get(uri("/missing"), emptyMap()) }.message!! shouldContain "HTTP 404"
    }

    @Test
    fun `an unreachable service throws`() {
        val port = server.address.port
        server.stop(0)
        shouldThrow<SourceHttpException> { http.get(URI("http://127.0.0.1:$port/ok"), emptyMap()) }.message!! shouldContain "could not reach"
    }

    @Test
    fun `only http and https are fetched`() {
        shouldThrow<IllegalArgumentException> { http.get(URI("file:///etc/passwd"), emptyMap()) }
    }
}
