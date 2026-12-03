package io.github.wahdanz.deskpanel.security

import okhttp3.OkHttpClient
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/** Parsed out-of-band pairing QR URI (`loy-pair://v1?host=...&port=...&spki=sha256/...&nonce=...&exp=...`). */
data class PairingQrUri(
    val host: String,
    val port: Int,
    val spkiSha256: String,
    val pairNonce: String,
    val expiresAtSec: Long,
) {
    val httpsBaseUrl: String get() = "https://$host:$port"

    companion object {
        fun parse(rawUri: String, nowSec: Long = System.currentTimeMillis() / 1000L): PairingQrUri {
            val trimmed = rawUri.trim()
            val uri = try {
                URI(trimmed)
            } catch (e: Exception) {
                throw IllegalArgumentException("Malformed pairing QR URI")
            }
            if (uri.scheme != "loy-pair" || uri.host != "v1") {
                throw IllegalArgumentException("Unsupported pairing URI scheme or version")
            }
            val params = (uri.rawQuery ?: "")
                .split("&")
                .filter { it.isNotBlank() }
                .associate { pair ->
                    val idx = pair.indexOf('=')
                    if (idx < 0) pair to ""
                    else URLDecoder.decode(pair.substring(0, idx), "UTF-8") to
                        URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                }
            val host = params["host"].orEmpty().trim()
            val port = params["port"]?.toIntOrNull() ?: 0
            val spki = params["spki"].orEmpty().trim()
            val nonce = params["nonce"].orEmpty().trim()
            val exp = params["exp"]?.toLongOrNull() ?: 0L
            if (host.isEmpty() || port !in 1..65535 || !spki.startsWith("sha256/") || nonce.length < 16) {
                throw IllegalArgumentException("Missing or invalid pairing QR fields")
            }
            if (exp < nowSec) {
                throw IllegalArgumentException("Pairing QR code has expired")
            }
            return PairingQrUri(host, port, spki, nonce, exp)
        }
    }
}

/**
 * Cryptographically bound 6-digit Short Authentication String (SAS) matching Python
 * `app/security_core/tls.py:compute_spki_sas`.
 */
object SpkiSas {
    private val rng = SecureRandom()

    fun generateClientNonce(): String {
        val bytes = ByteArray(16)
        rng.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun compute(joinId: String, spkiSha256: String, clientNonce: String, serverNonce: String): String {
        require(joinId.isNotBlank() && spkiSha256.startsWith("sha256/") && clientNonce.length >= 16 && serverNonce.isNotBlank()) {
            "Invalid SAS inputs"
        }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(joinId.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal("$spkiSha256|$clientNonce|$serverNonce".toByteArray(Charsets.UTF_8))
        val unsigned = ((digest[0].toLong() and 0xFF) shl 24) or
            ((digest[1].toLong() and 0xFF) shl 16) or
            ((digest[2].toLong() and 0xFF) shl 8) or
            (digest[3].toLong() and 0xFF)
        val num = (unsigned % 900_000L) + 100_000L
        return num.toString().padStart(6, '0')
    }
}

/** Thrown when the TLS peer certificate's SPKI does not match any authenticated pinned SPKI. */
class PinMismatchException(
    val expectedPins: Set<String>,
    val observedPin: String?,
) : CertificateException("Host certificate pin mismatch (observed=${observedPin ?: "none"})")

/**
 * Strict SPKI SHA-256 certificate pinning for local-hub WSS/HTTPS connections (ADR-001).
 *
 * Security invariants:
 * - Never trusts arbitrary certificates (no trust-all X509TrustManager).
 * - Hostname verification verifies that the negotiated TLS session's leaf certificate SPKI
 *   matches the exact pinned SPKI set established out-of-band (QR or SAS).
 * - Supports dual-pinning `(currentSpki, nextSpki)` for graceful certificate rotation.
 */
object TlsPinning {
    fun spkiSha256(cert: X509Certificate): String {
        val encoded = cert.publicKey.encoded
        val digest = MessageDigest.getInstance("SHA-256").digest(encoded)
        return "sha256/" + Base64.getEncoder().encodeToString(digest)
    }

    fun buildPinnedOkHttpClient(
        expectedSpkis: Set<String>,
        connectTimeoutSec: Long = 5L,
        pingIntervalSec: Long = 20L,
    ): OkHttpClient {
        val pins = expectedSpkis.filter { it.startsWith("sha256/") }.toSet()
        require(pins.isNotEmpty()) { "At least one sha256/ SPKI pin is required" }

        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException("Client certificates not supported")
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw PinMismatchException(pins, null)
                val observed = spkiSha256(leaf)
                if (observed !in pins) {
                    throw PinMismatchException(pins, observed)
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslCtx = SSLContext.getInstance("TLSv1.2").apply {
            init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        }

        return OkHttpClient.Builder()
            .sslSocketFactory(sslCtx.socketFactory, trustManager)
            .hostnameVerifier { _, session ->
                try {
                    val leaf = session.peerCertificates.firstOrNull() as? X509Certificate ?: return@hostnameVerifier false
                    spkiSha256(leaf) in pins
                } catch (_: SSLPeerUnverifiedException) {
                    false
                }
            }
            .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .pingInterval(pingIntervalSec, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Read the peer leaf certificate's SPKI SHA-256 during initial SAS pairing ONLY.
     * The returned fingerprint is NOT trusted until the user visually confirms the SPKI-bound
     * 6-digit SAS on both the Mac and this device.
     */
    @Throws(IOException::class)
    fun probePeerSpkiForSas(host: String, port: Int, timeoutMs: Int = 5_000): String {
        var observed: String? = null
        val probeTm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull() ?: throw CertificateException("No peer certificate")
                observed = spkiSha256(leaf)
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslCtx = SSLContext.getInstance("TLSv1.2").apply {
            init(null, arrayOf<TrustManager>(probeTm), SecureRandom())
        }
        val sock = sslCtx.socketFactory.createSocket() as SSLSocket
        sock.use {
            it.connect(java.net.InetSocketAddress(host, port), timeoutMs)
            it.soTimeout = timeoutMs
            it.startHandshake()
        }
        return observed ?: throw IOException("Could not read peer certificate SPKI")
    }
}
