package dev.cubewhy.freefilemanager.vfs.remote

import android.util.Xml
import dev.cubewhy.freefilemanager.vfs.DiskUsage
import dev.cubewhy.freefilemanager.vfs.remote.protocols.WebDavOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class WebDavRemoteClient(
    private val displayName: String,
    private val options: WebDavOptions,
    private val cacheDir: File
) : RemoteClient {

    private val nonceCount = AtomicInteger(0)
    private val random = SecureRandom()

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .apply {
            if (options.useHttps && options.trustSelfSignedCert) {
                val sslContext = TlsTrustHelper.createTrustAllSslContext()
                sslSocketFactory(sslContext.socketFactory, TlsTrustHelper.trustAllManager)
                hostnameVerifier(TlsTrustHelper.trustAllHostnameVerifier)
            }
        }
        .build()

    private fun buildUrl(relativePath: String, trailingSlash: Boolean = false): String {
        val scheme = if (options.useHttps) "https" else "http"
        val defaultPort = if (options.useHttps) 443 else 80
        val hostPart = if (options.host.contains(':') && !options.host.startsWith("[")) {
            "[${options.host}]"
        } else {
            options.host
        }
        val portPart = if (options.port == defaultPort) "" else ":${options.port}"
        val fullPath = combineRemotePath(options.basePath, relativePath)
        val encodedPath = encodePath(fullPath)
        val suffix = if (trailingSlash && !encodedPath.endsWith("/")) "/" else ""
        return "$scheme://$hostPart$portPart$encodedPath$suffix"
    }

    private fun encodePath(rawPath: String): String {
        val segments = rawPath.trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return "/"
        return "/" + segments.joinToString("/") { seg ->
            URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
        }
    }

    private fun normalizeDecodedPath(rawHref: String): String {
        val pathOnly = runCatching {
            if (rawHref.startsWith("http://", true) || rawHref.startsWith("https://", true)) {
                URI(rawHref).rawPath ?: rawHref
            } else {
                rawHref
            }
        }.getOrDefault(rawHref)
        val decoded = runCatching {
            URLDecoder.decode(pathOnly.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(pathOnly)
        val trimmed = decoded.trimEnd('/')
        return if (trimmed.isEmpty()) "/" else trimmed
    }

    private fun executeWithAuth(builder: Request.Builder): Response {
        val initialRequest = builder.apply {
            if (!options.anonymous && options.username.isNotBlank()) {
                header(
                    "Authorization",
                    Credentials.basic(options.username, options.password, Charsets.UTF_8)
                )
            }
        }.build()

        val firstResp = httpClient.newCall(initialRequest).execute()
        if (firstResp.code != 401 || options.anonymous || options.username.isBlank()) {
            return firstResp
        }

        val challenges = firstResp.headers("WWW-Authenticate")
        val digestChallenge =
            challenges.firstOrNull { it.trim().startsWith("Digest ", ignoreCase = true) }
                ?: return firstResp

        firstResp.close()
        val digestAuth = buildDigestHeader(
            challenge = digestChallenge,
            method = initialRequest.method,
            uri = initialRequest.url.encodedPath + (initialRequest.url.encodedQuery?.let { "?$it" }
                ?: ""),
            username = options.username,
            password = options.password
        ) ?: throw IOException("WebDAV authentication failed (401)")

        val retryReq = initialRequest.newBuilder()
            .header("Authorization", digestAuth)
            .build()
        return httpClient.newCall(retryReq).execute()
    }

    private fun buildDigestHeader(
        challenge: String,
        method: String,
        uri: String,
        username: String,
        password: String
    ): String? {
        val params = parseDigestParams(challenge.substringAfter(' ', ""))
        val realm = params["realm"] ?: return null
        val nonce = params["nonce"] ?: return null
        val opaque = params["opaque"]
        val algorithm = params["algorithm"]?.uppercase(Locale.US) ?: "MD5"
        val hashAlg = when {
            algorithm.startsWith("SHA-256") -> "SHA-256"
            else -> "MD5"
        }
        val qopList = params["qop"]?.split(',')?.map { it.trim() }.orEmpty()
        val selectedQop = if ("auth" in qopList) "auth" else null

        val ha1 = hashHex(hashAlg, "$username:$realm:$password")
        val ha2 = hashHex(hashAlg, "$method:$uri")

        val responseHash: String
        val ncHex: String?
        val cnonce: String?
        if (selectedQop != null) {
            ncHex = String.format(Locale.US, "%08x", nonceCount.incrementAndGet())
            val cnonceBytes = ByteArray(8).also { random.nextBytes(it) }
            cnonce = cnonceBytes.joinToString("") { "%02x".format(it) }
            responseHash = hashHex(hashAlg, "$ha1:$nonce:$ncHex:$cnonce:$selectedQop:$ha2")
        } else {
            ncHex = null
            cnonce = null
            responseHash = hashHex(hashAlg, "$ha1:$nonce:$ha2")
        }

        return buildString {
            append("Digest username=\"").append(username).append("\", ")
            append("realm=\"").append(realm).append("\", ")
            append("nonce=\"").append(nonce).append("\", ")
            append("uri=\"").append(uri).append("\", ")
            append("algorithm=").append(algorithm).append(", ")
            if (selectedQop != null) {
                append("qop=").append(selectedQop).append(", ")
                append("nc=").append(ncHex).append(", ")
                append("cnonce=\"").append(cnonce).append("\", ")
            }
            if (!opaque.isNullOrEmpty()) {
                append("opaque=\"").append(opaque).append("\", ")
            }
            append("response=\"").append(responseHash).append("\"")
        }
    }

    private fun parseDigestParams(raw: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val regex = Regex("""([a-zA-Z0-9_-]+)\s*=\s*(?:"([^"]*)"|([^,\s]*))""")
        for (match in regex.findAll(raw)) {
            val key = match.groupValues[1].lowercase(Locale.US)
            val value = match.groupValues[2].ifEmpty { match.groupValues[3] }
            result[key] = value
        }
        return result
    }

    private fun hashHex(algorithm: String, input: String): String {
        val digest = MessageDigest.getInstance(algorithm).digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private data class DavPropEntry(
        val href: String,
        val isDirectory: Boolean,
        val size: Long,
        val lastModified: Long,
        val quotaUsed: Long?,
        val quotaAvailable: Long?
    )

    private fun propfind(relativePath: String, depth: String): List<DavPropEntry> {
        val url = buildUrl(relativePath, trailingSlash = depth == "1")
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Depth", depth)
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA_TYPE))

        executeWithAuth(reqBuilder).use { resp ->
            if (resp.code !in 200..299) {
                throw IOException("WebDAV PROPFIND failed (${resp.code} ${resp.message})")
            }
            val bodyStream = resp.body.byteStream()
            return parseMultiStatus(bodyStream)
        }
    }

    private fun parseMultiStatus(input: InputStream): List<DavPropEntry> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(input, "UTF-8")

        val results = mutableListOf<DavPropEntry>()
        var inResponse = false
        var href = ""
        var isDir = false
        var size = 0L
        var lastModified = 0L
        var quotaUsed: Long? = null
        var quotaAvailable: Long? = null

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name?.lowercase(Locale.US).orEmpty()
                    when (tag) {
                        "response" -> {
                            inResponse = true
                            href = ""
                            isDir = false
                            size = 0L
                            lastModified = 0L
                            quotaUsed = null
                            quotaAvailable = null
                        }

                        "href" -> if (inResponse && href.isEmpty()) {
                            href = readTextSafe(parser).trim()
                        }

                        "collection" -> if (inResponse) {
                            isDir = true
                        }

                        "getcontentlength" -> if (inResponse) {
                            size = readTextSafe(parser).trim().toLongOrNull() ?: 0L
                        }

                        "getlastmodified" -> if (inResponse) {
                            lastModified = parseHttpDate(readTextSafe(parser).trim())
                        }

                        "quota-used-bytes" -> if (inResponse) {
                            quotaUsed = readTextSafe(parser).trim().toLongOrNull()
                        }

                        "quota-available-bytes" -> if (inResponse) {
                            quotaAvailable = readTextSafe(parser).trim().toLongOrNull()
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    if (parser.name?.equals("response", ignoreCase = true) == true && inResponse) {
                        if (href.isNotEmpty()) {
                            results.add(
                                DavPropEntry(
                                    href = href,
                                    isDirectory = isDir,
                                    size = size,
                                    lastModified = lastModified,
                                    quotaUsed = quotaUsed,
                                    quotaAvailable = quotaAvailable
                                )
                            )
                        }
                        inResponse = false
                    }
                }
            }
            event = parser.next()
        }
        return results
    }

    private fun readTextSafe(parser: XmlPullParser): String {
        return if (parser.next() == XmlPullParser.TEXT) {
            parser.text.orEmpty()
        } else {
            ""
        }
    }

    private fun parseHttpDate(raw: String): Long {
        if (raw.isBlank()) return 0L
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "EEE, dd-MMM-yyyy HH:mm:ss zzz"
        )
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                }.parse(raw)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return 0L
    }

    override suspend fun testConnection() = withContext(Dispatchers.IO) {
        propfind("", "0")
        Unit
    }

    override suspend fun list(relativePath: String): List<RemoteEntry> =
        withContext(Dispatchers.IO) {
            val targetNormalized =
                normalizeDecodedPath(combineRemotePath(options.basePath, relativePath))
            val rawEntries = propfind(relativePath, "1")
            rawEntries.mapNotNull { entry ->
                val entryNormalized = normalizeDecodedPath(entry.href)
                if (entryNormalized == targetNormalized) return@mapNotNull null
                val name = entryNormalized.substringAfterLast('/')
                if (name.isEmpty()) return@mapNotNull null
                RemoteEntry(
                    name = name,
                    isDirectory = entry.isDirectory,
                    size = if (entry.isDirectory) 0L else entry.size.coerceAtLeast(0L),
                    lastModified = entry.lastModified.coerceAtLeast(0L)
                )
            }
        }

    override suspend fun stat(relativePath: String): RemoteEntry? = withContext(Dispatchers.IO) {
        val cleanRel = relativePath.trim('/')
        if (cleanRel.isEmpty()) {
            return@withContext RemoteEntry(name = displayName, isDirectory = true)
        }
        runCatching {
            val entries = propfind(cleanRel, "0")
            val first = entries.firstOrNull() ?: return@withContext null
            val name = cleanRel.substringAfterLast('/')
            RemoteEntry(
                name = name,
                isDirectory = first.isDirectory,
                size = if (first.isDirectory) 0L else first.size.coerceAtLeast(0L),
                lastModified = first.lastModified.coerceAtLeast(0L)
            )
        }.getOrNull()
    }

    override suspend fun exists(relativePath: String): Boolean = stat(relativePath) != null

    override suspend fun openInputStream(relativePath: String): InputStream =
        withContext(Dispatchers.IO) {
            val url = buildUrl(relativePath)
            val resp = executeWithAuth(Request.Builder().url(url).get())
            if (!resp.isSuccessful) {
                val code = resp.code
                val msg = resp.message
                resp.close()
                throw IOException("WebDAV GET failed ($code $msg)")
            }
            val body = resp.body
            val closed = AtomicBoolean(false)
            object : FilterInputStream(body.byteStream()) {
                override fun close() {
                    if (!closed.compareAndSet(false, true)) return
                    resp.use { _ ->
                        super.close()
                    }
                }
            }
        }

    override suspend fun openOutputStream(relativePath: String): OutputStream =
        withContext(Dispatchers.IO) {
            val stageDir = File(cacheDir, "webdav_upload_stage").apply { mkdirs() }
            val tempFile = File.createTempFile("dav_", ".tmp", stageDir)
            val fileOut = FileOutputStream(tempFile)
            val closed = AtomicBoolean(false)

            object : FilterOutputStream(fileOut) {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    out.write(b, off, len)
                }

                override fun close() {
                    if (!closed.compareAndSet(false, true)) return
                    try {
                        super.close()
                        val url = buildUrl(relativePath)
                        val reqBuilder = Request.Builder()
                            .url(url)
                            .put(tempFile.asRequestBody(OCTET_STREAM))
                        executeWithAuth(reqBuilder).use { resp ->
                            if (!resp.isSuccessful) {
                                throw IOException("WebDAV PUT failed (${resp.code} ${resp.message})")
                            }
                        }
                    } finally {
                        tempFile.delete()
                    }
                }
            }
        }

    override suspend fun createFile(relativePath: String) {
        withContext(Dispatchers.IO) {
            val url = buildUrl(relativePath)
            val reqBuilder = Request.Builder()
                .url(url)
                .put(ByteArray(0).toRequestBody(OCTET_STREAM))
            executeWithAuth(reqBuilder).use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("WebDAV create file failed (${resp.code} ${resp.message})")
                }
            }
        }
    }

    override suspend fun createDirectory(relativePath: String) {
        withContext(Dispatchers.IO) {
            val url = buildUrl(relativePath, trailingSlash = true)
            val reqBuilder = Request.Builder()
                .url(url)
                .method("MKCOL", ByteArray(0).toRequestBody(null))
            executeWithAuth(reqBuilder).use { resp ->
                if (!resp.isSuccessful && resp.code != 405) {
                    throw IOException("WebDAV MKCOL failed (${resp.code} ${resp.message})")
                }
            }
        }
    }

    override suspend fun delete(relativePath: String) {
        withContext(Dispatchers.IO) {
            val url = buildUrl(relativePath)
            val reqBuilder = Request.Builder()
                .url(url)
                .delete()
            executeWithAuth(reqBuilder).use { resp ->
                if (!resp.isSuccessful && resp.code != 404) {
                    throw IOException("WebDAV DELETE failed (${resp.code} ${resp.message})")
                }
            }
        }
    }

    override suspend fun rename(oldRelativePath: String, newRelativePath: String): Boolean =
        withContext(Dispatchers.IO) {
            val srcUrl = buildUrl(oldRelativePath)
            val dstUrl = buildUrl(newRelativePath)
            val reqBuilder = Request.Builder()
                .url(srcUrl)
                .header("Destination", dstUrl)
                .header("Overwrite", "T")
                .method("MOVE", ByteArray(0).toRequestBody(null))
            executeWithAuth(reqBuilder).use { resp -> resp.isSuccessful }
        }

    override suspend fun copyServerSide(
        sourceRelativePath: String,
        destinationRelativePath: String,
        recursive: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val srcUrl = buildUrl(sourceRelativePath)
            val dstUrl = buildUrl(destinationRelativePath)
            val reqBuilder = Request.Builder()
                .url(srcUrl)
                .header("Destination", dstUrl)
                .header("Overwrite", "T")
                .header("Depth", if (recursive) "infinity" else "0")
                .method("COPY", ByteArray(0).toRequestBody(null))
            executeWithAuth(reqBuilder).use { resp -> resp.isSuccessful }
        }.getOrDefault(false)
    }

    override suspend fun diskUsage(relativePath: String): DiskUsage? = withContext(Dispatchers.IO) {
        runCatching {
            val first = propfind(relativePath, "0").firstOrNull() ?: return@withContext null
            val used = first.quotaUsed ?: return@withContext null
            val avail = first.quotaAvailable ?: return@withContext null
            val total = used + avail
            if (total > 0L) DiskUsage(usedBytes = used, totalBytes = total) else null
        }.getOrNull()
    }

    override fun close() {
        httpClient.dispatcher.executorService.shutdown()
        httpClient.connectionPool.evictAll()
    }

    companion object {
        private val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()
        private val OCTET_STREAM = "application/octet-stream".toMediaType()
        private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8" ?>
<D:propfind xmlns:D="DAV:">
  <D:prop>
    <D:resourcetype/>
    <D:getcontentlength/>
    <D:getlastmodified/>
    <D:quota-used-bytes/>
    <D:quota-available-bytes/>
  </D:prop>
</D:propfind>"""
    }
}