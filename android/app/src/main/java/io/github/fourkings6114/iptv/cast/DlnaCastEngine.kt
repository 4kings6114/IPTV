package io.github.fourkings6114.iptv.cast

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.TimeUnit

data class DlnaRenderer(
    val id: String,
    val name: String,
    val manufacturer: String,
    val avTransportUrl: String,
    val renderingControlUrl: String?,
    val locationUrl: String,
)

/**
 * Pure-Kotlin DLNA / UPnP MediaRenderer discovery & AVTransport SOAP controller.
 * Works with Samsung Tizen, LG webOS, Sony, Xiaomi, Kodi, and VLC LAN renderers
 * without requiring Google Play Services.
 */
class DlnaCastEngine(private val baseClient: OkHttpClient) {
    private val client = baseClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun discover(context: Context, durationMs: Long = 2_800L): List<DlnaRenderer> =
        withContext(Dispatchers.IO) {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = runCatching {
                wifi?.createMulticastLock("fourkings_ssdp")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()

            val locations = LinkedHashSet<String>()
            try {
                val query = buildString {
                    append("M-SEARCH * HTTP/1.1\r\n")
                    append("HOST: 239.255.255.250:1900\r\n")
                    append("MAN: \"ssdp:discover\"\r\n")
                    append("MX: 2\r\n")
                    append("ST: urn:schemas-upnp-org:service:AVTransport:1\r\n")
                    append("\r\n")
                }.toByteArray(Charsets.UTF_8)

                DatagramSocket().use { socket ->
                    socket.soTimeout = 450
                    socket.broadcast = true
                    val group = InetAddress.getByName("239.255.255.250")
                    val packet = DatagramPacket(query, query.size, group, 1900)
                    runCatching { socket.send(packet) }
                    runCatching {
                        Thread.sleep(160)
                        socket.send(packet)
                    }

                    val buf = ByteArray(4096)
                    val deadline = System.currentTimeMillis() + durationMs
                    while (System.currentTimeMillis() < deadline && locations.size < MAX_DISCOVERED_LOCATIONS) {
                        try {
                            val resp = DatagramPacket(buf, buf.size)
                            socket.receive(resp)
                            val text = String(resp.data, 0, resp.length, Charsets.UTF_8)
                            extractHeader(text, "LOCATION")?.let { loc ->
                                if (locations.size < MAX_DISCOVERED_LOCATIONS && isPrivateLanHttp(loc)) {
                                    locations.add(loc)
                                }
                            }
                        } catch (_: SocketTimeoutException) {
                            // Continue listening until deadline
                        }
                    }
                }
            } catch (_: Throwable) {
                // Ignore socket errors on cellular-only devices
            } finally {
                runCatching { if (lock?.isHeld == true) lock.release() }
            }

            locations.mapNotNull { loc -> runCatching { fetchDescription(loc) }.getOrNull() }
                .distinctBy { it.avTransportUrl }
        }

    suspend fun castUrl(
        renderer: DlnaRenderer,
        streamUrl: String,
        title: String,
        mimeType: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val didl = buildDidlLite(title, streamUrl, mimeType)
            val setBody = """
                <u:SetAVTransportURI xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <InstanceID>0</InstanceID>
                  <CurrentURI>${xmlEscape(streamUrl)}</CurrentURI>
                  <CurrentURIMetaData>${xmlEscape(didl)}</CurrentURIMetaData>
                </u:SetAVTransportURI>
            """.trimIndent()
            sendSoap(renderer.avTransportUrl, "urn:schemas-upnp-org:service:AVTransport:1", "SetAVTransportURI", setBody)

            val playBody = """
                <u:Play xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <InstanceID>0</InstanceID>
                  <Speed>1</Speed>
                </u:Play>
            """.trimIndent()
            sendSoap(renderer.avTransportUrl, "urn:schemas-upnp-org:service:AVTransport:1", "Play", playBody)
        }
    }

    suspend fun pause(renderer: DlnaRenderer): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = """
                <u:Pause xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <InstanceID>0</InstanceID>
                </u:Pause>
            """.trimIndent()
            sendSoap(renderer.avTransportUrl, "urn:schemas-upnp-org:service:AVTransport:1", "Pause", body)
        }
    }

    suspend fun play(renderer: DlnaRenderer): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = """
                <u:Play xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <InstanceID>0</InstanceID>
                  <Speed>1</Speed>
                </u:Play>
            """.trimIndent()
            sendSoap(renderer.avTransportUrl, "urn:schemas-upnp-org:service:AVTransport:1", "Play", body)
        }
    }

    suspend fun stop(renderer: DlnaRenderer): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = """
                <u:Stop xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <InstanceID>0</InstanceID>
                </u:Stop>
            """.trimIndent()
            sendSoap(renderer.avTransportUrl, "urn:schemas-upnp-org:service:AVTransport:1", "Stop", body)
        }
    }

    private fun sendSoap(controlUrl: String, serviceType: String, action: String, innerXml: String) {
        if (!isPrivateLanHttp(controlUrl)) {
            error("Blocked non-LAN DLNA control URL")
        }
        val envelope = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>$innerXml</s:Body>
</s:Envelope>"""
        val req = Request.Builder()
            .url(controlUrl)
            .header("SOAPACTION", "\"$serviceType#$action\"")
            .post(envelope.toRequestBody("text/xml; charset=utf-8".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("DLNA $action HTTP ${resp.code}")
            }
        }
    }

    private fun fetchDescription(locationUrl: String): DlnaRenderer? {
        if (!isPrivateLanHttp(locationUrl)) return null
        val req = Request.Builder().url(locationUrl).build()
        val xml = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body ?: return null
            val len = body.contentLength()
            if (len > MAX_DESCRIPTION_BYTES) return null
            val out = java.io.ByteArrayOutputStream(8192)
            val chunk = ByteArray(8192)
            var total = 0
            body.byteStream().use { ins ->
                while (true) {
                    val n = ins.read(chunk)
                    if (n == -1) break
                    total += n
                    if (total > MAX_DESCRIPTION_BYTES) return null
                    out.write(chunk, 0, n)
                }
            }
            out.toString(Charsets.UTF_8.name())
        }
        val factory = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
        }
        val p = factory.newPullParser()
        p.setInput(StringReader(xml))

        var friendlyName = ""
        var manufacturer = ""
        var udn = ""
        var inService = false
        var curServiceType = ""
        var curControlUrl = ""
        var avTransport: String? = null
        var renderingControl: String? = null
        var curTag = ""

        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    curTag = p.name.substringAfter(':').lowercase()
                    if (curTag == "service") {
                        inService = true
                        curServiceType = ""
                        curControlUrl = ""
                    }
                }
                XmlPullParser.TEXT -> {
                    val t = p.text?.trim().orEmpty()
                    if (t.isNotEmpty()) {
                        if (inService) {
                            when (curTag) {
                                "servicetype" -> curServiceType = t
                                "controlurl" -> curControlUrl = t
                            }
                        } else {
                            when (curTag) {
                                "friendlyname" -> if (friendlyName.isEmpty()) friendlyName = t
                                "manufacturer" -> if (manufacturer.isEmpty()) manufacturer = t
                                "udn" -> if (udn.isEmpty()) udn = t
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val end = p.name.substringAfter(':').lowercase()
                    if (end == "service") {
                        if (curServiceType.contains("AVTransport", ignoreCase = true) && curControlUrl.isNotBlank()) {
                            val resolved = resolveUrl(locationUrl, curControlUrl)
                            if (isPrivateLanHttp(resolved)) avTransport = resolved
                        } else if (curServiceType.contains("RenderingControl", ignoreCase = true) && curControlUrl.isNotBlank()) {
                            val resolved = resolveUrl(locationUrl, curControlUrl)
                            if (isPrivateLanHttp(resolved)) renderingControl = resolved
                        }
                        inService = false
                    }
                    curTag = ""
                }
            }
            ev = p.next()
        }
        val ctrl = avTransport ?: return null
        return DlnaRenderer(
            id = "dlna:${udn.ifBlank { ctrl }}",
            name = friendlyName.ifBlank { URI(locationUrl).host ?: "Smart TV" },
            manufacturer = manufacturer,
            avTransportUrl = ctrl,
            renderingControlUrl = renderingControl,
            locationUrl = locationUrl,
        )
    }

    private fun resolveUrl(base: String, rel: String): String =
        runCatching { URI(base).resolve(rel).toString() }.getOrDefault(rel)

    private fun extractHeader(raw: String, name: String): String? =
        raw.lineSequence()
            .firstOrNull { it.startsWith("$name:", ignoreCase = true) }
            ?.substringAfter(':')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun buildDidlLite(title: String, url: String, mimeType: String): String =
        """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="1" parentID="0" restricted="1"><dc:title>${xmlEscape(title)}</dc:title><upnp:class>object.item.videoItem.videoBroadcast</upnp:class><res protocolInfo="http-get:*:${xmlEscape(mimeType)}:*">${xmlEscape(url)}</res></item></DIDL-Lite>"""

    private fun xmlEscape(s: String): String =
        s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

    companion object {
        private const val MAX_DISCOVERED_LOCATIONS = 24
        private const val MAX_DESCRIPTION_BYTES = 256 * 1024

        /**
         * Restricts SSDP `LOCATION` and resolved SOAP `controlURL` targets strictly to private
         * LAN addresses (RFC 1918 / link-local), rejecting loopback (`127.0.0.1`/`::1`), wildcard,
         * multicast, public internet hosts, userinfo credentials, and non-HTTP(S) schemes.
         */
        fun isPrivateLanHttp(url: String): Boolean {
            val clean = url.trim()
            if (clean.isEmpty() || clean.length > 2048 || clean.any { it == '\r' || it == '\n' || it == '\u0000' }) {
                return false
            }
            val uri = runCatching { URI(clean) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            if (!uri.userInfo.isNullOrEmpty()) return false
            val host = uri.host?.trim()?.lowercase() ?: return false
            if (host == "localhost" || host == "localhost.localdomain") return false
            val addrs = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return false
            if (addrs.isEmpty()) return false
            return addrs.all { addr ->
                !addr.isLoopbackAddress &&
                    !addr.isAnyLocalAddress &&
                    !addr.isMulticastAddress &&
                    addr.hostAddress != "169.254.169.254" &&
                    (addr.isSiteLocalAddress || addr.isLinkLocalAddress)
            }
        }
    }
}
