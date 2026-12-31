package com.uk.tube.v2.core

import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.util.concurrent.TimeUnit

object OkHttpProvider {
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /** Pre-warms DNS/TLS connection to YouTube so the first search/video tap feels instant. */
    fun prewarm() {
        Thread {
            try {
                val req = okhttp3.Request.Builder()
                    .url("https://www.youtube.com/generate_204")
                    .header("User-Agent", USER_AGENT)
                    .build()
                client.newCall(req).execute().close()
            } catch (_: Exception) {
            }
        }.start()
    }

    val newPipeDownloader: Downloader by lazy {
        object : Downloader() {
            override fun execute(request: Request): Response {
                val method = request.httpMethod()
                val url = request.url()
                val headers = request.headers()
                val bodyBytes = request.dataToSend()

                val reqBody = if (bodyBytes != null) {
                    bodyBytes.toRequestBody(null)
                } else if (method.equals("POST", true) || method.equals("PUT", true)) {
                    ByteArray(0).toRequestBody(null)
                } else {
                    null
                }

                val builder = okhttp3.Request.Builder()
                    .url(url)
                    .method(method, reqBody)
                    .header("User-Agent", USER_AGENT)

                for ((name, values) in headers) {
                    if (name.equals("User-Agent", true)) continue
                    if (values.isEmpty()) continue
                    if (values.size == 1) {
                        builder.header(name, values[0])
                    } else {
                        for (v in values) builder.addHeader(name, v)
                    }
                }

                client.newCall(builder.build()).execute().use { resp ->
                    if (resp.code == 429) {
                        throw ReCaptchaException("reCaptcha Challenge requested", url)
                    }
                    val bodyStr = resp.body?.string() ?: ""
                    val latestUrl = resp.request.url.toString()
                    return Response(
                        resp.code,
                        resp.message,
                        resp.headers.toMultimap(),
                        bodyStr,
                        latestUrl
                    )
                }
            }
        }
    }
}
