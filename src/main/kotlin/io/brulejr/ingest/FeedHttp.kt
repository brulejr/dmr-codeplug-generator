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

import io.brulejr.pluginapi.source.SourceHttp
import io.brulejr.pluginapi.source.SourceHttpException
import io.brulejr.pluginapi.source.SourceResponse
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration

/**
 * The application's [SourceHttp] (ADR-0026): one shared client for every source, the §7
 * User-Agent, and no retry. Only a 2xx answer is returned; any other status, and a service
 * that cannot be reached in time, throws [SourceHttpException].
 */
class FeedHttp(
    private val client: HttpClient,
    private val noRedirects: HttpClient,
    private val userAgent: String,
    private val readTimeout: Duration,
) : SourceHttp {

    override fun get(uri: URI, headers: Map<String, String>): SourceResponse {
        require(uri.scheme == "https" || uri.scheme == "http") { "a source may only fetch http(s) URLs, not '$uri'" }
        val request = HttpRequest.newBuilder(uri).GET().timeout(readTimeout).apply {
            headers.forEach { (name, value) -> if (!name.equals("User-Agent", ignoreCase = true)) header(name, value) }
            header("User-Agent", userAgent)
        }.build()
        val authenticated = headers.keys.any { it.equals("Authorization", ignoreCase = true) }
        val response = try {
            (if (authenticated) noRedirects else client).send(request, HttpResponse.BodyHandlers.ofInputStream())
        } catch (e: HttpTimeoutException) {
            throw SourceHttpException("${uri.host} did not answer in time", cause = e)
        } catch (e: IOException) {
            throw SourceHttpException("could not reach ${uri.host}: ${e.message ?: e.javaClass.simpleName}", cause = e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw SourceHttpException("the request to ${uri.host} was interrupted", cause = e)
        }
        val status = response.statusCode()
        if (status !in 200..299) {
            response.body().close()
            val retryAfter = response.headers().firstValue("Retry-After").orElse(null)
            val reason = when {
                status == 429 -> "is limiting requests (HTTP 429${retryAfter?.let { "; retry after $it" } ?: ""})"
                status >= 500 -> "is having trouble (HTTP $status)"
                else -> "refused the request (HTTP $status)"
            }
            throw SourceHttpException("${uri.host} $reason", status)
        }
        val names = response.headers().map().mapKeys { it.key.lowercase() }
        return SourceResponse(status, names, response.body())
    }

    companion object {
        fun client(connectTimeout: Duration, redirects: HttpClient.Redirect): HttpClient =
            HttpClient.newBuilder().connectTimeout(connectTimeout).followRedirects(redirects).build()
    }
}
