package io.legado.app.data.entities.readRecord

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "readRecordSession",
    indices = [
        // 降序顺向扫描避免反向扫描时颠倒同时间戳记录的顺序。
        Index(value = ["startTime"], orders = [Index.Order.DESC]),
        // 单列时间索引会使按书排序转为全索引扫描，复合索引保留按书定位能力。
        Index(
            value = ["deviceId", "bookName", "bookAuthor", "startTime"],
            orders = [Index.Order.ASC, Index.Order.ASC, Index.Order.ASC, Index.Order.DESC]
        )
    ]
)
data class ReadRecordSession(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val deviceId: String = "",
    val bookName: String = "",
    @ColumnInfo(defaultValue = "")
    val bookAuthor: String = "",

    val startTime: Long = 0,
    val endTime: Long = 0,

    val words: Long = 0,
    @ColumnInfo(defaultValue = "")
    val durChapterTitle: String = ""
)
