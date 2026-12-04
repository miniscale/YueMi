package io.legado.app.utils

import android.annotation.SuppressLint
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import cn.hutool.core.lang.Validator
import io.legado.app.constant.AppLog
import io.legado.app.help.config.AppConfig
import okhttp3.internal.publicsuffix.PublicSuffixDatabase
import splitties.systemservices.connectivityManager
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.net.URL
import java.util.BitSet
import java.util.Enumeration

/** 网络传输类型判断、URL 处理、编码状态检查及 IP 地址辅助方法。 */
@Suppress("unused", "MemberVisibilityCanBePrivate")
object NetworkUtils {

    /**
     * 判断活动网络是否属于 Wi-Fi、移动数据、以太网或 VPN。
     * 仅检查传输类型，不验证互联网能力、连通性或服务器是否可达。
     */
    @SuppressLint("ObsoleteSdkInt")
    @Suppress("DEPRECATION")
    fun isAvailable(): Boolean {
        if (Build.VERSION.SDK_INT < 23) {
            val mWiFiNetworkInfo = connectivityManager.activeNetworkInfo
            if (mWiFiNetworkInfo != null) {
                // WIFI
                return mWiFiNetworkInfo.type == ConnectivityManager.TYPE_WIFI ||
                        // 移动数据
                        mWiFiNetworkInfo.type == ConnectivityManager.TYPE_MOBILE ||
                        // 以太网
                        mWiFiNetworkInfo.type == ConnectivityManager.TYPE_ETHERNET ||
                        // VPN
                        mWiFiNetworkInfo.type == ConnectivityManager.TYPE_VPN
            }
        } else {
            val network = connectivityManager.activeNetwork
            if (network != null) {
                val nc = connectivityManager.getNetworkCapabilities(network)
                if (nc != null) {
                    // WIFI
                    return nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                            // 移动数据
                            nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                            // 以太网
                            nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                            // VPN
                            nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                }
            }
        }
        return false
    }

    private val notNeedEncodingQuery: BitSet by lazy {
        val bitSet = BitSet(256)
        for (i in 'a'.code..'z'.code) {
            bitSet.set(i)
        }
        for (i in 'A'.code..'Z'.code) {
            bitSet.set(i)
        }
        for (i in '0'.code..'9'.code) {
            bitSet.set(i)
        }
        for (char in "!$&()*+,-./:;=?@[\\]^_`{|}~") {
            bitSet.set(char.code)
        }
        return@lazy bitSet
    }

    private val notNeedEncodingForm: BitSet by lazy {
        val bitSet = BitSet(256)
        for (i in 'a'.code..'z'.code) {
            bitSet.set(i)
        }
        for (i in 'A'.code..'Z'.code) {
            bitSet.set(i)
        }
        for (i in '0'.code..'9'.code) {
            bitSet.set(i)
        }
        for (char in "*-._") {
            bitSet.set(char.code)
        }
        return@lazy bitSet
    }

    /**
     * 检查查询字符串是否仅含本工具允许原样保留的字符或有效的 %HH 转义。
     * 不执行编码：空格、# 和单引号不被接受，+ 被视为允许保留的字符。
     * %HH 接受大小写十六进制；空字符串返回 true。
     */
    fun encodedQuery(str: String): Boolean {
        var needEncode = false
        var i = 0
        while (i < str.length) {
            val c = str[i]
            if (notNeedEncodingQuery.get(c.code)) {
                i++
                continue
            }
            if (c == '%' && i + 2 < str.length) {
                // 检查百分号后是否为两个十六进制字符。
                val c1 = str[++i]
                val c2 = str[++i]
                if (isDigit16Char(c1) && isDigit16Char(c2)) {
                    i++
                    continue
                }
            }
            // 当前字符不在允许集合内，且不是有效的百分号转义。
            needEncode = true
            break
        }

        return !needEncode
    }

    /**
     * 检查表单字符串是否仅含 ASCII 字母、数字、*-._ 或有效的 %HH 转义。
     * 不执行编码，空格和 + 均返回 false；%HH 允许大小写十六进制，空串返回 true。
     */
    fun encodedForm(str: String): Boolean {
        var needEncode = false
        var i = 0
        while (i < str.length) {
            val c = str[i]
            if (notNeedEncodingForm.get(c.code)) {
                i++
                continue
            }
            if (c == '%' && i + 2 < str.length) {
                // 检查百分号后是否为两个十六进制字符。
                val c1 = str[++i]
                val c2 = str[++i]
                if (isDigit16Char(c1) && isDigit16Char(c2)) {
                    i++
                    continue
                }
            }
            // 当前字符不在允许集合内，且不是有效的百分号转义。
            needEncode = true
            break
        }

        return !needEncode
    }

    /**
     * 判断c是否是16进制的字符
     */
    private fun isDigit16Char(c: Char): Boolean {
        return c in '0'..'9' || c in 'A'..'F' || c in 'a'..'f'
    }

    /**
     * 去掉基础地址中首个逗号及其后内容，再解析相对地址。
     * 基础地址为空或解析失败时返回去除首尾空白的相对地址。
     */
    fun getAbsoluteURL(baseURL: String?, relativePath: String): String {
        if (baseURL.isNullOrEmpty()) return relativePath.trim()
        var absoluteUrl: URL? = null
        try {
            absoluteUrl = URL(baseURL.substringBefore(","))
        } catch (e: Exception) {
            e.printOnDebug()
        }
        return getAbsoluteURL(absoluteUrl, relativePath)
    }

    /**
     * 以 [baseURL] 解析相对地址，失败时返回去除首尾空白的输入。
     * 基础地址非空时先保留 dp:、bubble:、绝对 URL 和 data URL；
     * 随后将以小写 javascript 开头的输入转为空串，其余交由 URL 解析。
     */
    fun getAbsoluteURL(baseURL: URL?, relativePath: String): String {
        val relativePathTrim = relativePath.trim()
        if (baseURL == null) return relativePathTrim

        // 拦截自定义协议，不进行 URL 拼接，直接原样返回
        if (relativePathTrim.startsWith("dp:", ignoreCase = true) ||
            relativePathTrim.startsWith("bubble:", ignoreCase = true)) {
            return relativePathTrim
        }

        if (relativePathTrim.isAbsUrl()) return relativePathTrim
        if (relativePathTrim.isDataUrl()) return relativePathTrim
        if (relativePathTrim.startsWith("javascript")) return ""
        var relativeUrl = relativePathTrim
        try {
            val parseUrl = URL(baseURL, relativePath)
            relativeUrl = parseUrl.toString()
            return relativeUrl
        } catch (e: Exception) {
            AppLog.put("网址拼接出错\n${e.localizedMessage}", e)
        }
        return relativeUrl
    }

    /** 仅处理 HTTP(S) 前缀，从索引 9 起查找首个斜杠并截取其前内容；不解析 URL 结构。 */
    fun getBaseUrl(url: String?): String? {
        url ?: return null
        if (url.startsWith("http://", true)
            || url.startsWith("https://", true)
        ) {
            val index = url.indexOf("/", 9)
            return if (index == -1) {
                url
            } else url.substring(0, index)
        }
        return null
    }

    /**
     * 提取 Cookie 使用的可注册域名；IP 地址原样保留。
     * 非 HTTP(S) 输入原样返回；URL 解析或域名查询异常时返回 getBaseUrl 的结果。
     * http://1.2.3.4 => 1.2.3.4
     * https://www.example.com =>  example.com
     * http://www.biquge.com.cn => biquge.com.cn
     * http://www.content.example.com => example.com
     */
    fun getSubDomain(url: String): String {
        val baseUrl = getBaseUrl(url) ?: return url
        return kotlin.runCatching {
            val mURL = URL(baseUrl)
            val host: String = mURL.host
            // 此处仅处理 getBaseUrl 接受的 HTTP(S) 地址。
            // IP 地址不参与公共后缀计算。
            if (isIPAddress(host)) return host
            // 使用 PublicSuffixDatabase 提取有效顶级域名及其前一级。
            PublicSuffixDatabase.get().getEffectiveTldPlusOne(host) ?: host
        }.getOrDefault(baseUrl)
    }

    /** 提取可注册域名或 IP；非 HTTP(S) 输入或处理异常返回 null。 */
    fun getSubDomainOrNull(url: String): String? {
        val baseUrl = getBaseUrl(url) ?: return null
        return kotlin.runCatching {
            val mURL = URL(baseUrl)
            val host: String = mURL.host
            // 此处仅处理 getBaseUrl 接受的 HTTP(S) 地址。
            // IP 地址不参与公共后缀计算。
            if (isIPAddress(host)) return host
            // 使用 PublicSuffixDatabase 提取有效顶级域名及其前一级。
            PublicSuffixDatabase.get().getEffectiveTldPlusOne(host) ?: host
        }.getOrDefault(null)
    }

    /** 提取 HTTP(S) 地址的完整 host；非 HTTP(S) 返回输入，解析异常返回基础地址。 */
    fun getDomain(url: String): String {
        val baseUrl = getBaseUrl(url) ?: return url
        return kotlin.runCatching {
            URL(baseUrl).host
        }.getOrDefault(baseUrl)
    }

    /**
     * 枚举所有网络接口上的非回环 IPv4 地址，不检查接口是否启用。
     * 获取接口枚举抛出 SocketException 时返回空列表。
     */
    fun getLocalIPAddress(): List<InetAddress> {
        val enumeration: Enumeration<NetworkInterface>
        try {
            enumeration = NetworkInterface.getNetworkInterfaces()
        } catch (e: SocketException) {
            e.printOnDebug()
            return emptyList()
        }

        val addressList = mutableListOf<InetAddress>()

        while (enumeration.hasMoreElements()) {
            val nif = enumeration.nextElement()
            val addresses = nif.inetAddresses ?: continue
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (!address.isLoopbackAddress && isIPv4Address(address.hostAddress)) {
                    addressList.add(address)
                }
            }
        }
        return addressList
    }

    /**
     * 按本工具约束检查 IPv4：非空、首字符为 1–9、恰有三个点，且通过 Validator。
     * 因此首段以 0 开头的地址不会被接受。
     */
    fun isIPv4Address(input: String?): Boolean {
        return input != null && input.isNotEmpty()
                && input[0] in '1'..'9'
                && input.count { it == '.' } == 3
                && Validator.isIpv4(input)
    }

    /**
     * 检查非空且含冒号的输入是否通过 Validator 的 IPv6 校验。
     */
    fun isIPv6Address(input: String?): Boolean {
        return input != null && input.contains(":") && Validator.isIpv6(input)
    }

    /**
     * 是否通过本工具的 IPv4 或 IPv6 校验。
     */
    fun isIPAddress(input: String?): Boolean {
        return isIPv4Address(input) || isIPv6Address(input)
    }

}