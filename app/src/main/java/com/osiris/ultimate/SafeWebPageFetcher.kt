package com.osiris.ultimate

import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.IDN
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Fetches a small number of public HTTPS pages for research.
 *
 * DNS answers are validated and then pinned into OkHttp's connection attempt through
 * the Dns interface. Redirects, cookies, non-HTML responses, and unbounded bodies are
 * deliberately disabled. This is defense in depth, not a substitute for OS-level
 * network egress controls.
 */
internal class SafeWebPageFetcher(
    private val dns: Dns = PublicInternetDns
) {
    fun fetch(rawUrl: String): ExtractedWebPage {
        val url = validateUrl(rawUrl)
        val client = OkHttpClient.Builder()
            .dns(dns)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(0, 1, TimeUnit.NANOSECONDS))
            .build()
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "text/html, application/xhtml+xml;q=0.9")
            .header("User-Agent", USER_AGENT)
            .build()

        client.newCall(request).execute().use { response ->
            if (response.code in 300..399) {
                throw IOException("Страница перенаправляет запрос; переход заблокирован.")
            }
            if (!response.isSuccessful) {
                throw IOException("Страница вернула HTTP ${response.code}.")
            }
            val contentType = response.header("Content-Type").orEmpty()
                .substringBefore(';').trim().lowercase()
            if (contentType != "text/html" && contentType != "application/xhtml+xml") {
                throw IOException("Страница вернула неподдерживаемый тип содержимого.")
            }
            val body = response.body ?: throw IOException("Страница вернула пустой ответ.")
            if (body.contentLength() > MAX_RESPONSE_BYTES) {
                throw IOException("HTML-страница превышает допустимый размер.")
            }
            val bytes = body.byteStream().use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_RESPONSE_BYTES) {
                        throw IOException("HTML-страница превышает допустимый размер.")
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val html = bytes.toString(Charsets.UTF_8.name())
            return extract(html, url.toString())
        }
    }

    internal fun validateUrl(rawUrl: String): HttpUrl {
        require(rawUrl.length in 1..MAX_URL_CHARS) { "Недопустимая длина URL." }
        val url = rawUrl.toHttpUrlOrNull() ?: throw IllegalArgumentException("Некорректный URL.")
        require(url.isHttps && url.port == 443) { "Разрешены только HTTPS-ссылки на стандартном порту." }
        require(url.username.isEmpty() && url.password.isEmpty()) { "URL с учётными данными запрещён." }
        require(url.host.isNotBlank() && !url.host.contains(':') && !isIpv4Literal(url.host)) {
            "IP-адреса в URL запрещены; требуется публичное доменное имя."
        }
        val asciiHost = runCatching { IDN.toASCII(url.host) }.getOrElse {
            throw IllegalArgumentException("Некорректное доменное имя.")
        }
        require(asciiHost.isNotBlank() && !asciiHost.equals("localhost", true) &&
            !asciiHost.endsWith(".localhost", true) &&
            !asciiHost.endsWith(".local", true) &&
            !asciiHost.endsWith(".internal", true)) {
            "Локальные доменные имена запрещены."
        }
        return url
    }

    internal fun extract(html: String, sourceUrl: String): ExtractedWebPage {
        require(html.length <= MAX_RESPONSE_BYTES) { "HTML-страница превышает допустимый размер." }
        val document = Jsoup.parse(html, sourceUrl)
        document.select(
            "script,style,noscript,template,svg,canvas,iframe,object,embed,form," +
                "nav,footer,header,aside,dialog,button,input,select,textarea"
        ).remove()
        document.select("[hidden], [aria-hidden=true]").remove()
        val contentRoot = document.selectFirst("main, article") ?: document.body()
        val text = contentRoot?.text().orEmpty()
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_EXTRACTED_TEXT_CHARS)
        if (text.isBlank()) throw IOException("В HTML не найден читаемый текст.")
        val title = document.title().trim().take(MAX_TITLE_CHARS).ifBlank {
            urlHost(sourceUrl)
        }
        val canonicalCandidate = document.selectFirst("link[rel~=canonical]")?.absUrl("href")
        val canonical = canonicalCandidate?.takeIf { candidate ->
            val parsed = candidate.toHttpUrlOrNull()
            parsed != null && parsed.isHttps && parsed.host.equals(urlHost(sourceUrl), true)
        }
        val description = document.selectFirst("meta[name=description]")?.attr("content")
            ?.replace(Regex("\\s+"), " ")?.trim()?.take(MAX_DESCRIPTION_CHARS).orEmpty()
        return ExtractedWebPage(
            title = title,
            sourceUrl = sourceUrl,
            canonicalUrl = canonical,
            description = description,
            text = text
        )
    }

    private fun urlHost(value: String): String =
        value.toHttpUrlOrNull()?.host.orEmpty()

    private fun isIpv4Literal(host: String): Boolean =
        host.matches(Regex("[0-9.]+")) || host.startsWith("[")

    companion object {
        private const val CONNECT_TIMEOUT_SECONDS = 8L
        private const val READ_TIMEOUT_SECONDS = 10L
        private const val CALL_TIMEOUT_SECONDS = 15L
        private const val MAX_URL_CHARS = 2_048
        private const val MAX_RESPONSE_BYTES = 1_000_000
        private const val MAX_TITLE_CHARS = 240
        private const val MAX_DESCRIPTION_CHARS = 500
        private const val MAX_EXTRACTED_TEXT_CHARS = 6_000
        private const val USER_AGENT = "OSIRIS-Ultimate/1.0 (Android; bounded read-only research)"

        internal fun validateDnsAnswers(addresses: List<InetAddress>) {
            if (addresses.isEmpty() || addresses.any { !isPublicAddress(it) }) {
                throw UnknownHostException("Домен разрешается в непубличный или зарезервированный IP-адрес.")
            }
        }

        internal fun isPublicAddress(address: InetAddress): Boolean {
            if (address.isAnyLocalAddress || address.isLoopbackAddress ||
                address.isLinkLocalAddress || address.isSiteLocalAddress ||
                address.isMulticastAddress) return false
            val bytes = address.address
            if (address is Inet4Address && bytes.size == 4) {
                val a = bytes[0].toInt() and 0xff
                val b = bytes[1].toInt() and 0xff
                val c = bytes[2].toInt() and 0xff
                return when {
                    a == 0 || a == 10 || a == 127 || a >= 224 -> false
                    a == 100 && b in 64..127 -> false
                    a == 169 && b == 254 -> false
                    a == 172 && b in 16..31 -> false
                    a == 192 && b == 168 -> false
                    a == 192 && b == 0 && c == 0 -> false
                    a == 192 && b == 0 && c == 2 -> false
                    a == 192 && b == 88 && c == 99 -> false
                    a == 198 && b in 18..19 -> false
                    a == 198 && b == 51 && c == 100 -> false
                    a == 203 && b == 0 && c == 113 -> false
                    else -> true
                }
            }
            if (address is Inet6Address && bytes.size == 16) {
                val first = bytes[0].toInt() and 0xff
                val second = bytes[1].toInt() and 0xff
                val inGlobalUnicast = (first and 0xe0) == 0x20
                val documentationPrefix = first == 0x20 && second == 0x01 &&
                    (bytes[2].toInt() and 0xff) == 0x0d &&
                    (bytes[3].toInt() and 0xff) == 0xb8
                val specialPurpose2001Prefix = first == 0x20 && second == 0x01 &&
                    (((bytes[2].toInt() and 0xff) shl 8) or (bytes[3].toInt() and 0xff)) <= 0x01ff
                val sixToFourPrefix = first == 0x20 && second == 0x02
                return inGlobalUnicast && !documentationPrefix && !specialPurpose2001Prefix && !sixToFourPrefix
            }
            return false
        }
    }
}

private object PublicInternetDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = try {
            InetAddress.getAllByName(hostname).toList()
        } catch (error: Exception) {
            throw UnknownHostException("Не удалось разрешить публичный адрес узла.")
        }
        SafeWebPageFetcher.validateDnsAnswers(addresses)
        return addresses
    }
}

internal data class ExtractedWebPage(
    val title: String,
    val sourceUrl: String,
    val canonicalUrl: String?,
    val description: String,
    val text: String
)
