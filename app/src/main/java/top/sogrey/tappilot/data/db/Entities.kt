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
    val delayMs: Long,
)

/** 脚本 + 点位的聚合查询结果（Room @Relation 装配，一次查询带出点位）。 */
data class ScriptWithPoints(
    @Embedded val script: ScriptEntity,
    @Relation(parentColumn = "id", entityColumn = "scriptId")
    val points: List<PointEntity>,
)
