package io.legado.app.domain.model

/** 渐进目录的提交结果。只有 DEFERRED 可沿用上次快照等待下一批，REJECTED 必须停止刷新。 */
enum class TocRefreshResult {
    COMMITTED,
    DEFERRED,
    REJECTED,
}
