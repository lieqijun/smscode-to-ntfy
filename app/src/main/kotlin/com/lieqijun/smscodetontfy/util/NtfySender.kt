package com.lieqijun.smscodetontfy.util

import android.util.Base64
import android.util.Log
import com.lieqijun.smscodetontfy.data.NtfyConfig
import java.io.ByteArrayInputStream
import java.net.URL
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * 通过 ntfy HTTP API 推送消息。
 * - 地址：POST {server}/{topic}
 * - 鉴权：Authorization: Bearer {token}（可选）
 * - mTLS：若配置了客户端证书，则在 TLS 握手时出示
 * - 服务端证书：宽松信任（兼容自签/内网域名，无需手动填 CA）
 */
object NtfySender {
    private const val TAG = "NtfySender"

    private val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
    })

    // 每条短信都会走一次 send，而 SSLContext 初始化要解密 p12 + 派生密钥，没必要重复做。
    // 按「客户端证书密文」做 key 缓存，证书换了自然重建。
    @Volatile private var sslKey: String? = null
    @Volatile private var sslCtx: SSLContext? = null

    @Synchronized
    private fun sslContext(clientCert: String): SSLContext {
        sslCtx?.let { if (sslKey == clientCert) return it }
        val ctx = SSLContext.getInstance("TLS")
        val kmf = if (clientCert.isNotEmpty()) {
            val pkcs12 = ClientCertCrypto.decrypt(
                Base64.decode(clientCert, Base64.DEFAULT)
            )
            val pwd = ClientCertCrypto.deriveBksPassword()
            val ks = KeyStore.getInstance("PKCS12")
            ks.load(ByteArrayInputStream(pkcs12), pwd.toCharArray())
            KeyManagerFactory.getInstance("X509").apply { init(ks, pwd.toCharArray()) }
        } else null
        ctx.init(kmf?.keyManagers, trustAll, SecureRandom())
        sslKey = clientCert
        sslCtx = ctx
        return ctx
    }

    fun send(config: NtfyConfig, message: String, title: String = "smscode"): Boolean {
        var conn: HttpsURLConnection? = null
        return try {
            val base = config.server.trim().trimEnd('/')
            val url = URL("$base/${config.topic.trim()}")
            val c = url.openConnection() as HttpsURLConnection
            conn = c
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 15000
            c.readTimeout = 15000
            c.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
            c.setRequestProperty("X-Title", title)
            if (config.token.isNotEmpty()) {
                c.setRequestProperty("Authorization", "Bearer ${config.token}")
            }
            c.sslSocketFactory = sslContext(config.clientCert).socketFactory
            c.hostnameVerifier = HostnameVerifier { _, _ -> true }

            c.outputStream.use { it.write(message.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            Log.i(TAG, "send to ${config.server}/${config.topic} -> HTTP $code")
            code in 200..299
        } catch (e: Exception) {
            Log.e(TAG, "send failed: ${e.message}")
            false
        } finally {
            // 以前异常路径不 disconnect，socket 只能等 GC，连着发几条就会堆住
            conn?.disconnect()
        }
    }
}
