package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import io.legado.app.data.entities.Cache

/**
 * 缓存数据访问接口
 */
@Dao
interface CacheDao {

    @Query("select * from caches where `key` = :key")
    fun get(key: String): Cache?

    @Query("select value from caches where `key` = :key and (deadline = 0 or deadline > :now)")
    fun get(key: String, now: Long): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg cache: Cache)

    @Query("delete from caches where `key` = :key")
    fun delete(key: String)

    @Query(
        """select * from caches
        where (`key` like 'v_%'
        or `key` like 'userInfo_%'
        or `key` like 'loginHeader_%'
        or `key` like 'sourceVariable_%'
        or `key` like 'infoMap_%')
        and (deadline = 0 or deadline > :now)"""
    )
    fun getRuntimeSourceCaches(now: Long): List<Cache>

    @Query(
        """select count(*) from caches
        where (`key` like 'v_%'
        or `key` like 'userInfo_%'
        or `key` like 'loginHeader_%'
        or `key` like 'sourceVariable_%'
        or `key` like 'infoMap_%')
        and (deadline = 0 or deadline > :now)"""
    )
    fun getRuntimeSourceCacheCount(now: Long): Int

    /**
     * 存储统计包含过期行。前缀截至首个下划线（含），按字面量区分大小写；
     * 键值按 UTF-8 字节计，deadline 固定计 8 字节。LIMIT -1 防止 SQLite 展平子查询，
     * 让分组临时表只保存前缀和字节数，不复制缓存正文。
     */
    @Query(
        """select prefix, count(*) as itemCount, sum(entryBytes) as totalBytes
        from (
            select substr(`key`, 1, instr(`key`, '_')) as prefix,
                length(cast(`key` as blob)) + coalesce(length(cast(`value` as blob)), 0) + 8 as entryBytes
            from caches
            where prefix in (:prefixes)
            limit -1
        )
        group by prefix"""
    )
    fun getRuntimeSourceCacheStats(prefixes: List<String>): List<RuntimeSourceCacheStat>

    data class RuntimeSourceCacheStat(val prefix: String, val itemCount: Int, val totalBytes: Long)

    /** 按字面前缀匹配变量键，避免 LIKE 将分隔符和源地址中的 `_`、`%` 当作通配符。 */
    @Query(
        """delete from caches where instr(`key`, 'v_' || :key || '_') = 1
        or `key` = 'userInfo_' || :key
        or `key` = 'loginHeader_' || :key
        or `key` = 'sourceVariable_' || :key
        or `key` = 'infoMap_' || :key"""
    )
    fun deleteSourceVariables(key: String)

    /** 与 [getRuntimeSourceCacheStats] 一致：按首个下划线截取前缀，区分大小写并包含过期行。 */
    @Query(
        """delete from caches
        where substr(`key`, 1, instr(`key`, '_')) in
            ('v_', 'userInfo_', 'loginHeader_', 'sourceVariable_', 'infoMap_')"""
    )
    fun deleteAllRuntimeSourceCaches()

    @Query("delete from caches where substr(`key`, 1, length(:prefix)) = :prefix")
    fun deleteRuntimeSourceCachesByPrefix(prefix: String)

    @Query("delete from caches where deadline > 0 and deadline < :now")
    fun clearDeadline(now: Long)

}
