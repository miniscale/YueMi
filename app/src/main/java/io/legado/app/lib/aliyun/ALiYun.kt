package io.legado.app.lib.aliyun

/** 阿里云集成占位对象；应用尚未实现令牌获取。 */
object ALiYun {

    /**
     * 为兼容已有集成而保留的空实现。
     *
     * @deprecated 此方法不会获取令牌，不能依赖它进行身份验证。
     */
    @Deprecated("Aliyun token retrieval is not implemented")
    fun getToken() {
        // 在实际集成和令牌契约明确前，刻意保留为空实现。
    }
}