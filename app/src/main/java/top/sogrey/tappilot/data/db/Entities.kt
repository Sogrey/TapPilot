package top.sogrey.tappilot.data.db

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

/**
 * 脚本实体（对应设计文档 4.1 ScriptEntity）。
 */
@Entity(tableName = "scripts")
data class ScriptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val loopMode: String,          // LoopMode.name
    val loopCount: Int,
    val globalIntervalMs: Long,
    val pressDurationMs: Long,
    val jitterRadiusPx: Int,
    val jitterIntervalMs: Long,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * 点位实体。onDelete CASCADE：删脚本连带删点。
 */
@Entity(
    tableName = "points",
    foreignKeys = [
        ForeignKey(
            entity = ScriptEntity::class,
            parentColumns = ["id"],
            childColumns = ["scriptId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("scriptId")],
)
data class PointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val scriptId: Long,
    val order: Int,
    val x: Float,
    val y: Float,
    /** SWIPE 终点 / AREA_CLICK 矩形对角坐标。 */
    val x2: Float = 0f,
    val y2: Float = 0f,
    val delayMs: Long,
    /** 事件类型名（ActionType.name），null/未知视为 CLICK（兼容 v1 数据）。 */
    val type: String? = null,
    /** 按压时长（CLICK/LONG_PRESS）。 */
    val pressMs: Long = 50L,
    /** 滑动时长（SWIPE）。 */
    val swipeMs: Long = 300L,
    /** 多指点击手指数（MULTI_CLICK）。 */
    val fingerCount: Int = 2,
)

/** 脚本 + 点位的聚合查询结果（Room @Relation 装配，一次查询带出点位）。 */
data class ScriptWithPoints(
    @Embedded val script: ScriptEntity,
    @Relation(parentColumn = "id", entityColumn = "scriptId")
    val points: List<PointEntity>,
)
