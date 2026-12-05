# 备份加密协议与导出边界

适用范围：`help/storage/BackupCrypto.kt`、`BackupAES.kt`、`BackupExportSecurity.kt` 及本地、选择性、Web 备份出口。本文描述当前实现，持续有效；源码与本文不符时以源码为准。

## 文件信封 LGBK2

新整包导出使用 AES-256-GCM，认证标签 128 位。完整头部作为 AAD；密码通过 PBKDF2WithHmacSHA1 派生 256 位密钥，不使用设备绑定密钥。每次加密独立生成盐和 nonce。

| 偏移（字节） | 长度 | 内容                            |
| ------------ | ---- | ------------------------------- |
| 0            | 5    | ASCII `LGBK2`                   |
| 5            | 4    | 大端有符号 int32，PBKDF2 迭代数 |
| 9            | 16   | SecureRandom 随机盐             |
| 25           | 12   | SecureRandom 随机 nonce         |
| 37           | 其余 | 密文及末尾 16 字节 GCM 标签     |

当前写入 600000 轮；读取只接受 100000..2000000（含端点）。先检查范围、完整读取头部再执行 KDF，避免恶意头部要求无限成本。版本由 magic 区分，不在未知版本上尝试明文回退。篡改头部、错误密码、截断或标签错误均应失败。

Android 最低版本为 API 23。[官方 SecretKeyFactory 参考表](https://developer.android.google.cn/reference/javax/crypto/SecretKeyFactory?hl=en) 列出 PBKDF2withHmacSHA1 从 API 10 可用，而 PBKDF2withHmacSHA256 从 API 26 可用；因此当前不用 SHA256 变体。600000 轮是固定策略选择，不是设备自动校准结果；需要在低端设备验证成本后才能宣称可用性能。

文件操作使用显式 `Cipher.update` / `doFinal`，不使用 `CipherInputStream`。[Oracle JCA 文档](https://docs.oracle.com/javase/8/docs/api/javax/crypto/CipherInputStream.html) 明确警告后者可能吞掉完整性检查异常。先输出唯一临时文件，`doFinal` 认证成功并再次检查取消后才重命名发布；失败或取消清理本次临时输出，保留原有目标。恢复调用方必须在解密返回成功后才解压、校验和写入数据库。

## 字段与历史备份

`BackupAES.encryptBase64(String)` 新写入 `LGBF2:` 加 Base64 编码的完整 LGBK2 信封，`decryptStr(String)` 保持调用兼容。服务器配置与非空 WebDAV 密码使用该字段格式；空设置保持空字符串，空服务器列表保持 `[]`。

历史文件 `LGBK1`（5 字节 magic、12 字节 IV、旧 SHA-256 密码密钥和 GCM 载荷）只读。历史字段没有新前缀，继续按旧 MD5 十六进制前 16 字节作为 AES 密钥读取，包括历史空密码字段。旧算法不再写新备份。带 `LGBF2:` 的数据认证失败不得尝试旧算法或明文；新导出拒绝空白密码。

## 三个出口与密码策略

本地备份、选择性备份与 Web 下载在交付文件前共用 `BackupExportSecurity.protectArchive`。`backupEncrypt=true` 时必须有非空白密码，整包转为 LGBK2；WebDAV 上传识别已有信封避免二次封装。备份清单的 encrypted 标记跟随本次捕获的开关。恢复前快照也遵循相同保护规则。

`backupEncrypt=false` 时整包仍为 ZIP，已知非空服务器配置、WebDAV 密码使用 LGBF2 字段。选中这些非空数据但没有密码时，在导出前明确拒绝并要求设置密码，不回退明文；未选中或已知数据为空时允许无密码导出。不能把此策略理解为会自动清除所有凭据：书源脚本、直链配置、自定义字符串等可自行保存密码或令牌，当前不扫描这些任意内容。导出入口应在操作前可见提示该边界，建议设置密码并打开整包加密。

旧备份副本不会因新加密算法自动更新或擦除。用户应重导一份新备份、验证恢复后，自行处理本地、云端和共享位置的旧副本。新信封通常不能由只支持旧格式的版本读取，应使用支持当前协议的版本恢复。

## 验证边界

纯 JVM 回归覆盖随机盐、往返、错误密码、篡改、截断、KDF 边界、旧文件/字段、空密码写入拒绝、认证后取消与临时文件清理。出口 helper 测试不能替代真实本地、SAF、Web 下载和 WebDAV 端到端验证。Android API 23/低端设备的实际 provider 行为、内存、取消延迟和性能须单独验收；宿主 JVM 时间不能代表低端设备。GCM provider 可能缓冲解密数据，大备份应覆盖内存压力场景。
