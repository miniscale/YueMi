package io.legado.app.help.http

import android.annotation.SuppressLint
import android.net.http.X509TrustManagerExtensions
import io.legado.app.utils.printOnDebug


import java.io.IOException
import java.io.InputStream
import java.security.KeyManagementException
import java.security.KeyStore
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.*

/**
 * 构造 TLS 客户端密钥管理器、服务端信任管理器及套接字工厂。
 * unsafe 成员显式跳过证书或主机名校验；常规工厂按传入的信任策略或证书集合配置。
 */
@Suppress("unused")
object SSLHelper {

    /**
     * 不检查证书链的信任管理器，会接受任意客户端与服务端证书，不能提供证书身份校验。
     */
    val unsafeTrustManager: X509TrustManager =
        @SuppressLint("CustomX509TrustManager")
        object : X509TrustManager {
            @SuppressLint("TrustAllX509TrustManager")
            @Throws(CertificateException::class)
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                // 不校验证书链，接受任意客户端证书
            }

            @SuppressLint("TrustAllX509TrustManager")
            @Throws(CertificateException::class)
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                // 不校验证书链，接受任意服务端证书
            }

            /** 供带主机名的检查入口使用，直接返回原始证书链，不校验证书或主机名。 */
            fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, host: String): List<X509Certificate> {
                return chain.toList()
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> {
                return arrayOf()
            }
        }

    val unsafeTrustManagerExtensions by lazy {
        X509TrustManagerExtensions(unsafeTrustManager)
    }

    /** 使用不校验证书链的信任管理器创建套接字工厂。 */
    val unsafeSSLSocketFactory: SSLSocketFactory by lazy {
        try {
            val sslContext = SSLContext.getInstance("SSL")
            sslContext.init(null, arrayOf(unsafeTrustManager), SecureRandom())
            sslContext.socketFactory
        } catch (e: Exception) {
            throw RuntimeException(e)
        }
    }

    /**
     * 始终返回 true 的主机名验证器，不检查 URL 主机名是否与证书中的服务端身份匹配。
     */
    val unsafeHostnameVerifier: HostnameVerifier = HostnameVerifier { _, _ -> true }

    /** 配套返回套接字工厂和用于初始化它的 X.509 信任管理器。 */
    class SSLParams {
        lateinit var sSLSocketFactory: SSLSocketFactory
        lateinit var trustManager: X509TrustManager
    }

    /**
     * 使用调用方提供的服务端信任策略构造 HTTPS 单向认证参数。
     * 不配置客户端密钥；算法或密钥管理初始化失败时返回 null。
     */
    fun getSslSocketFactory(trustManager: X509TrustManager): SSLParams? {
        return getSslSocketFactoryBase(trustManager, null, null)
    }

    /**
     * 将提供的 X.509 证书加入独立信任库，构造 HTTPS 单向认证参数。
     * 不自动合并系统信任库；证书导入后尝试关闭对应输入流，关闭失败仅记录调试信息。
     */
    fun getSslSocketFactory(vararg certificates: InputStream): SSLParams? {
        return getSslSocketFactoryBase(null, null, null, *certificates)
    }

    /**
     * 使用 BKS 客户端密钥库配置 HTTPS 双向认证参数。
     * [bksFile] 和 [password] 用于读取客户端私钥及证书链，供服务端验证客户端身份；
     * [certificates] 单独构建服务端信任库，不自动合并系统信任库。
     */
    fun getSslSocketFactory(
        bksFile: InputStream,
        password: String,
        vararg certificates: InputStream
    ): SSLParams? {
        return getSslSocketFactoryBase(null, bksFile, password, *certificates)
    }

    /**
     * 使用 BKS 客户端密钥库和自定义服务端信任策略配置 HTTPS 双向认证参数。
     * [bksFile] 与 [password] 提供客户端私钥及证书链；[trustManager] 负责服务端证书校验，不能为空。
     */
    fun getSslSocketFactory(
        bksFile: InputStream,
        password: String,
        trustManager: X509TrustManager
    ): SSLParams? {
        return getSslSocketFactoryBase(trustManager, bksFile, password)
    }

    private fun getSslSocketFactoryBase(
        trustManager: X509TrustManager?,
        bksFile: InputStream?,
        password: String?,
        vararg certificates: InputStream
    ): SSLParams? {
        val sslParams = SSLParams()
        try {
            val keyManagers = prepareKeyManager(bksFile, password)
            val trustManagers = prepareTrustManager(*certificates)
            val manager: X509TrustManager = trustManager ?: chooseTrustManager(trustManagers)
            // 创建 TLS 上下文，使用选定的服务端信任策略
            val sslContext = SSLContext.getInstance("TLS")
            // keyManagers 提供客户端身份材料；manager 决定是否信任服务端证书链
            sslContext.init(keyManagers, arrayOf<TrustManager>(manager), null)
            // 通过sslContext获取SSLSocketFactory对象
            sslParams.sSLSocketFactory = sslContext.socketFactory
            sslParams.trustManager = manager
            return sslParams
        } catch (e: NoSuchAlgorithmException) {
            e.printOnDebug()
        } catch (e: KeyManagementException) {
            e.printOnDebug()
        }
        return null
    }

    /** 从 BKS 密钥库读取客户端身份材料；参数缺失或加载失败时返回 null，不在此关闭输入流。 */
    private fun prepareKeyManager(bksFile: InputStream?, password: String?): Array<KeyManager>? {
        try {
            if (bksFile == null || password == null) return null
            val clientKeyStore = KeyStore.getInstance("BKS")
            clientKeyStore.load(bksFile, password.toCharArray())
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(clientKeyStore, password.toCharArray())
            return kmf.keyManagers
        } catch (e: Exception) {
            e.printOnDebug()
        }
        return null
    }

    /** 将显式传入的证书装入独立信任库；不以系统信任库作为默认后备。 */
    private fun prepareTrustManager(vararg certificates: InputStream): Array<TrustManager> {
        val certificateFactory = CertificateFactory.getInstance("X.509")
        // 创建一个默认类型的KeyStore，存储我们信任的证书
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType())
        keyStore.load(null)
        for ((index, certStream) in certificates.withIndex()) {
            val certificateAlias = index.toString()
            // 证书工厂根据证书文件的流生成证书 cert
            val cert = certificateFactory.generateCertificate(certStream)
            // 将 cert 作为可信证书放入到keyStore中
            keyStore.setCertificateEntry(certificateAlias, cert)
            try {
                certStream.close()
            } catch (e: IOException) {
                e.printOnDebug()
            }
        }
        //我们创建一个默认类型的TrustManagerFactory
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        //用我们之前的keyStore实例初始化TrustManagerFactory，这样tmf就会信任keyStore中的证书
        tmf.init(keyStore)
        //通过tmf获取TrustManager数组，TrustManager也会信任keyStore中的证书
        return tmf.trustManagers
    }

    private fun chooseTrustManager(trustManagers: Array<TrustManager>): X509TrustManager {
        for (trustManager in trustManagers) {
            if (trustManager is X509TrustManager) {
                return trustManager
            }
        }
        throw NullPointerException()
    }
}
