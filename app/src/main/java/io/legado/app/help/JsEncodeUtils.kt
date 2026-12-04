package io.legado.app.help

import android.util.Base64
import android.webkit.JavascriptInterface
import cn.hutool.crypto.digest.DigestUtil
import cn.hutool.crypto.digest.HMac
import cn.hutool.crypto.symmetric.SymmetricCrypto
import io.legado.app.help.crypto.AsymmetricCrypto
import io.legado.app.help.crypto.Sign
import io.legado.app.help.crypto.SymmetricCryptoAndroid
import io.legado.app.utils.MD5Utils


/**
 * 书源脚本通过 java 对象访问的加解密、摘要与消息鉴别码接口。
 *
 * 字符串密钥和初始化向量在通用构造入口按 UTF-8 转为字节；旧兼容方法需以各自实现为准，
 * 名称包含 Base64 不代表所有参数都会解码。新增接口时需同步维护脚本帮助文档。
 */
@Suppress("unused")
interface JsEncodeUtils {

    /** 返回完整的 MD5 十六进制摘要，供旧书源规则兼容使用。 */
    @JavascriptInterface
    fun md5Encode(str: String): String {
        return MD5Utils.md5Encode(str)
    }

    /** 返回完整 MD5 摘要中间的 16 个字符，保留旧规则的短摘要约定。 */
    @JavascriptInterface
    fun md5Encode16(str: String): String {
        return MD5Utils.md5Encode16(str)
    }


    //******************对称加密解密************************//

    /**
     * 在js中这样使用
     * java.createSymmetricCrypto(transformation, key, iv).decrypt(data)
     * java.createSymmetricCrypto(transformation, key, iv).decryptStr(data)

     * java.createSymmetricCrypto(transformation, key, iv).encrypt(data)
     * java.createSymmetricCrypto(transformation, key, iv).encryptBase64(data)
     * java.createSymmetricCrypto(transformation, key, iv).encryptHex(data)
     */

    /**
     * 按算法变换串构造加密器；密钥原样交给底层，初始化向量仅在非空时设置。
     * 需要复现解密结果时，调用方应保存并复用对应的密钥和初始化向量。
     */
    fun createSymmetricCrypto(
        transformation: String,
        key: ByteArray?,
        iv: ByteArray?
    ): SymmetricCrypto {
        val symmetricCrypto = SymmetricCryptoAndroid(transformation, key)
        return if (iv != null && iv.isNotEmpty()) symmetricCrypto.setIv(iv) else symmetricCrypto
    }

    fun createSymmetricCrypto(
        transformation: String,
        key: ByteArray
    ): SymmetricCrypto {
        return createSymmetricCrypto(transformation, key, null)
    }

    fun createSymmetricCrypto(
        transformation: String,
        key: String
    ): SymmetricCrypto {
        return createSymmetricCrypto(transformation, key, null)
    }

    fun createSymmetricCrypto(
        transformation: String,
        key: String,
        iv: String?
    ): SymmetricCrypto {
        return createSymmetricCrypto(
            transformation, key.encodeToByteArray(), iv?.encodeToByteArray()
        )
    }
    //******************非对称加密解密************************//

    /** 仅传入算法构造非对称加密器；调用方可通过返回对象配置自己的公钥或私钥。 */
    fun createAsymmetricCrypto(
        transformation: String
    ): AsymmetricCrypto {
        return AsymmetricCrypto(transformation)
    }

    //******************签名************************//
    fun createSign(
        algorithm: String
    ): Sign {
        return Sign(algorithm)
    }
    //******************旧版对称加解密兼容接口************************//

    // AES 兼容接口
    /**
     * AES 解码为 ByteArray
     * @param str 传入的AES加密的数据
     * @param key AES 解密的key
     * @param transformation AES加密的方式
     * @param iv 初始化向量字符串，按 UTF-8 转为字节；是否使用由变换串决定
     */
    @Deprecated(
        "过于繁琐弃用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).decrypt(str)")
    )
    fun aesDecodeToByteArray(
        str: String, key: String, transformation: String, iv: String
    ): ByteArray? {
        return createSymmetricCrypto(transformation, key, iv).decrypt(str)
    }

    /**
     * AES 解码为 String
     * @param str 传入的AES加密的数据
     * @param key AES 解密的key
     * @param transformation AES加密的方式
     * @param iv 初始化向量字符串，按 UTF-8 转为字节；是否使用由变换串决定
     */
    @Deprecated(
        "过于繁琐弃用,但是web需要调用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).decryptStr(str)")
    )
    @JavascriptInterface
    fun aesDecodeToString(
        str: String, key: String, transformation: String, iv: String
    ): String? {
        return createSymmetricCrypto(transformation, key, iv).decryptStr(str)
    }

    /**
     * AES 解密为字符串；密钥和初始化向量先进行 Base64 解码，模式与填充名称原样使用。
     *
     * @param data 十六进制或 Base64 编码的密文字符串
     * @param key Base64 编码的密钥
     * @param mode AES 模式
     * @param padding 填充方式名称
     * @param iv Base64 编码的初始化向量
     * @return 解密后的字符串
     */
    @Deprecated(
        "过于繁琐弃用,但是web需要调用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).decryptStr(data)")
    )
    @JavascriptInterface
    fun aesDecodeArgsBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String? {
        return createSymmetricCrypto(
            "AES/${mode}/${padding}",
            Base64.decode(key, Base64.NO_WRAP),
            Base64.decode(iv, Base64.NO_WRAP)
        ).decryptStr(data)
    }

    /**
     * 已经base64的AES 解码为 ByteArray
     * @param str 传入的AES Base64加密的数据
     * @param key AES 解密的key
     * @param transformation AES加密的方式
     * @param iv 初始化向量字符串，按 UTF-8 转为字节；是否使用由变换串决定
     */
    @Deprecated(
        "过于繁琐弃用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).decrypt(str)")
    )
    fun aesBase64DecodeToByteArray(
        str: String, key: String, transformation: String, iv: String
    ): ByteArray? {
        return createSymmetricCrypto(transformation, key, iv).decrypt(str)
    }

    /**
     * 已经base64的AES 解码为 String
     * @param str 传入的AES Base64加密的数据
     * @param key AES 解密的key
     * @param transformation AES加密的方式
     * @param iv 初始化向量字符串，按 UTF-8 转为字节；是否使用由变换串决定
     */
    @Deprecated(
        "过于繁琐弃用,但是web需要调用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).decryptStr(str)")
    )
    @JavascriptInterface
    fun aesBase64DecodeToString(
        str: String, key: String, transformation: String, iv: String
    ): String? {
        return createSymmetricCrypto(transformation, key, iv).decryptStr(str)
    }

    /**
     * 加密aes为ByteArray
     * @param data 传入的原始数据
     * @param key AES加密的key
     * @param transformation AES加密的方式
     * @param iv 初始化向量字符串，按 UTF-8 转为字节；是否使用由变换串决定
     */
    @Deprecated(
        "过于繁琐弃用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).decrypt(data)")
    )
    fun aesEncodeToByteArray(
        data: String, key: String, transformation: String, iv: String
    ): ByteArray? {
        return createSymmetricCrypto(transformation, key, iv).encrypt(data)
    }

    /**
     * 旧版 AES 字符串接口；当前实现实际调用 decryptStr，执行解密，不能按方法名理解为加密。
     * @param data 十六进制或 Base64 编码的密文字符串
     * @param key 对称密钥字符串，按 UTF-8 转为字节
     * @param transformation AES 解密变换串
     * @param iv 初始化向量字符串，按 UTF-8 转为字节；是否使用由变换串决定
     */
    @Deprecated(
        "过于繁琐弃用,但是web需要调用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).decryptStr(data)")
    )
    @JavascriptInterface
    fun aesEncodeToString(
        data: String, key: String, transformation: String, iv: String
    ): String? {
        return createSymmetricCrypto(transformation, key, iv).decryptStr(data)
    }

    /**
     * 加密aes后Base64化的ByteArray
     * @param data 传入的原始数据
     * @param key AES加密的key
     * @param transformation AES加密的方式
     * @param iv 初始化向量字符串，按 UTF-8 转为字节；是否使用由变换串决定
     */
    @Deprecated(
        "过于繁琐弃用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).encryptBase64(data).toByteArray()")
    )
    fun aesEncodeToBase64ByteArray(
        data: String, key: String, transformation: String, iv: String
    ): ByteArray? {
        return createSymmetricCrypto(transformation, key, iv).encryptBase64(data).toByteArray()
    }

    /**
     * 加密aes后Base64化的String
     * @param data 传入的原始数据
     * @param key AES加密的key
     * @param transformation AES加密的方式
     * @param iv 初始化向量字符串，按 UTF-8 转为字节；是否使用由变换串决定
     */
    @Deprecated(
        "过于繁琐弃用,但是web需要调用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).encryptBase64(data)")
    )
    @JavascriptInterface
    fun aesEncodeToBase64String(
        data: String, key: String, transformation: String, iv: String
    ): String? {
        return createSymmetricCrypto(transformation, key, iv).encryptBase64(data)
    }


    /**
     * AES 加密并将密文编码为 Base64；此旧接口把密钥与初始化向量直接作为 UTF-8 字符串使用。
     *
     * @param data 被加密的字符串
     * @param key 密钥字符串，直接按 UTF-8 转为字节，不进行 Base64 解码
     * @param mode 模式
     * @param padding 填充方式名称
     * @param iv 初始化向量字符串，按 UTF-8 转为字节；是否使用由变换串决定
     * @return 加密后的Base64
     */
    @Deprecated(
        "过于繁琐弃用,但是web需要调用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).encryptBase64(data)")
    )
    @JavascriptInterface
    fun aesEncodeArgsBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String? {
        return createSymmetricCrypto("AES/${mode}/${padding}", key, iv).encryptBase64(data)
    }

    // DES 兼容接口
    @Deprecated(
        "过于繁琐弃用,但是web需要调用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).decryptStr(data)")
    )
    @JavascriptInterface
    fun desDecodeToString(
        data: String, key: String, transformation: String, iv: String
    ): String? {
        return createSymmetricCrypto(transformation, key, iv).decryptStr(data)
    }

    @Deprecated(
        "过于繁琐弃用,但是web需要调用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).decryptStr(data)")
    )
    @JavascriptInterface
    fun desBase64DecodeToString(
        data: String, key: String, transformation: String, iv: String
    ): String? {
        return createSymmetricCrypto(transformation, key, iv).decryptStr(data)
    }

    @Deprecated(
        "过于繁琐弃用,但是web需要调用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).encrypt(data)")
    )
    @JavascriptInterface
    fun desEncodeToString(
        data: String, key: String, transformation: String, iv: String
    ): String? {
        return String(createSymmetricCrypto(transformation, key, iv).encrypt(data))
    }

    @Deprecated(
        "过于繁琐弃用,但是web需要调用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).encryptBase64(data)")
    )
    @JavascriptInterface
    fun desEncodeToBase64String(
        data: String, key: String, transformation: String, iv: String
    ): String? {
        return createSymmetricCrypto(transformation, key, iv).encryptBase64(data)
    }

    // 三重 DES 兼容接口
    /**
     * 3DES解密
     *
     * @param data 加密的字符串
     * @param key 密钥
     * @param mode 模式
     * @param padding 填充方式名称
     * @param iv 初始化向量字符串，按 UTF-8 转为字节
     * @return 解密后的字符串
     */
    @Deprecated(
        "过于繁琐弃用,但是web需要调用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).decryptStr(data)")
    )
    @JavascriptInterface
    fun tripleDESDecodeStr(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String? {
        return createSymmetricCrypto("DESede/${mode}/${padding}", key, iv).decryptStr(data)
    }

    /**
     * 三重 DES 解密；仅密钥进行 Base64 解码，初始化向量直接按 UTF-8 转为字节。
     *
     * @param data 加密的字符串
     * @param key Base64后的密钥
     * @param mode 模式
     * @param padding 填充方式名称
     * @param iv 初始化向量字符串，按 UTF-8 转为字节；是否使用由变换串决定
     * @return 解密后的字符串
     */
    @Deprecated(
        "过于繁琐弃用,但是web需要调用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).decryptStr(data)")
    )
    @JavascriptInterface
    fun tripleDESDecodeArgsBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String? {
        return createSymmetricCrypto(
            "DESede/${mode}/${padding}",
            Base64.decode(key, Base64.NO_WRAP),
            iv.encodeToByteArray()
        ).decryptStr(data)
    }


    /**
     * 3DES加密并转为Base64
     *
     * @param data 被加密的字符串
     * @param key 密钥
     * @param mode 模式
     * @param padding 填充方式名称
     * @param iv 初始化向量字符串，按 UTF-8 转为字节
     * @return 加密后的Base64
     */
    @Deprecated(
        "过于繁琐弃用,但是web需要调用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).encryptBase64(data)")
    )
    @JavascriptInterface
    fun tripleDESEncodeBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String? {
        return createSymmetricCrypto("DESede/${mode}/${padding}", key, iv)
            .encryptBase64(data)
    }

    /**
     * 三重 DES 加密并将密文编码为 Base64；仅密钥进行 Base64 解码，初始化向量按 UTF-8 转为字节。
     *
     * @param data 被加密的字符串
     * @param key Base64后的密钥
     * @param mode 模式
     * @param padding 填充方式名称
     * @param iv 初始化向量字符串，按 UTF-8 转为字节；是否使用由变换串决定
     * @return 加密后的Base64
     */
    @Deprecated(
        "过于繁琐弃用,但是web需要调用",
        ReplaceWith("createSymmetricCrypto(transformation, key, iv).encryptBase64(data)")
    )
    @JavascriptInterface
    fun tripleDESEncodeArgsBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String? {
        return createSymmetricCrypto(
            "DESede/${mode}/${padding}",
            Base64.decode(key, Base64.NO_WRAP),
            iv.encodeToByteArray()
        ).encryptBase64(data)
    }

//******************消息摘要/散列消息鉴别码************************//

    /**
     * 生成摘要，并转为16进制字符串
     *
     * @param data 被摘要数据
     * @param algorithm 摘要算法名称
     * @return 16进制字符串
     */
    @JavascriptInterface
    fun digestHex(
        data: String,
        algorithm: String,
    ): String {
        return DigestUtil.digester(algorithm).digestHex(data)
    }

    /**
     * 生成摘要，并转为Base64字符串
     *
     * @param data 被摘要数据
     * @param algorithm 摘要算法名称
     * @return Base64字符串
     */
    @JavascriptInterface
    fun digestBase64Str(
        data: String,
        algorithm: String,
    ): String {
        return Base64.encodeToString(DigestUtil.digester(algorithm).digest(data), Base64.NO_WRAP)
    }

    /**
     * 生成散列消息鉴别码，并转为16进制字符串
     *
     * @param data 被摘要数据
     * @param algorithm 消息鉴别码算法名称
     * @param key 密钥
     * @return 16进制字符串
     */
    @Suppress("FunctionName")
    @JavascriptInterface
    fun HMacHex(
        data: String,
        algorithm: String,
        key: String
    ): String {
        return HMac(algorithm, key.toByteArray()).digestHex(data)
    }

    /**
     * 生成散列消息鉴别码，并转为Base64字符串
     *
     * @param data 被摘要数据
     * @param algorithm 消息鉴别码算法名称
     * @param key 密钥
     * @return Base64字符串
     */
    @Suppress("FunctionName")
    @JavascriptInterface
    fun HMacBase64(
        data: String,
        algorithm: String,
        key: String
    ): String {
        return Base64.encodeToString(
            HMac(algorithm, key.toByteArray()).digest(data),
            Base64.NO_WRAP
        )
    }


}