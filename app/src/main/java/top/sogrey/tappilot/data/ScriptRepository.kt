package top.sogrey.tappilot.data

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import top.sogrey.tappilot.data.db.AppDatabase
import top.sogrey.tappilot.data.db.PointEntity
import top.sogrey.tappilot.data.db.ScriptDao
import top.sogrey.tappilot.data.db.ScriptEntity
import top.sogrey.tappilot.data.model.ActionType
import top.sogrey.tappilot.data.model.LoopMode
import top.sogrey.tappilot.data.model.TapPoint
import top.sogrey.tappilot.data.model.TapScript

/**
 * 脚本仓库：UI 只认 [TapScript]，Room 细节被封在这里。
 */
class ScriptRepository(private val dao: ScriptDao) {

    /** 列表观察：只带实体字段（点位数量需要时再查，避免列表 N+1）。 */
    fun observeScripts(): Flow<List<TapScript>> =
        dao.observeAll().map { list -> list.map { it.toModel() } }

    suspend fun count(): Int = dao.countScripts()

    suspend fun pointCount(scriptId: Long): Int = dao.countPoints(scriptId)

    suspend fun getScript(id: Long): TapScript? {
        val swp = dao.getWithPoints(id) ?: return null
        return swp.script.toModel(
            points = swp.points.sortedBy { it.order }
                .mapIndexed { index, p ->
                    TapPoint(
                        order = index, x = p.x, y = p.y, x2 = p.x2, y2 = p.y2,
                        type = p.type.toActionType(),
                        pressMs = p.pressMs, swipeMs = p.swipeMs,
                        fingerCount = p.fingerCount,
                        delayMs = p.delayMs,
                    )
                }
        )
    }

    /** 新建：返回新 id。 */
    suspend fun create(script: TapScript): Long {
        val now = System.currentTimeMillis()
        val id = dao.insertScript(script.toEntity(now, now))
        if (script.points.isNotEmpty()) {
            dao.insertPoints(script.points.mapIndexed { index, p -> p.toEntity(id, index) })
        }
        return id
    }

    /** 更新脚本参数与点位（点位全量替换）。 */
    suspend fun update(script: TapScript) {
        if (script.id == 0L) return
        val old = dao.getById(script.id) ?: return
        dao.updateScript(script.toEntity(old.createdAt, System.currentTimeMillis()).copy(id = script.id))
        dao.clearPoints(script.id)
        if (script.points.isNotEmpty()) {
            dao.insertPoints(script.points.mapIndexed { index, p -> p.toEntity(script.id, index) })
        }
    }

    suspend fun delete(id: Long) {
        dao.getById(id)?.let { dao.deleteScript(it) }
    }

    private fun ScriptEntity.toModel(points: List<TapPoint> = emptyList()) = TapScript(
        id = id,
        name = name,
        loopMode = runCatching { LoopMode.valueOf(loopMode) }.getOrDefault(LoopMode.SINGLE),
        loopCount = loopCount,
        globalIntervalMs = globalIntervalMs,
        pressDurationMs = pressDurationMs,
        jitterRadiusPx = jitterRadiusPx,
        jitterIntervalMs = jitterIntervalMs,
        points = points,
    )

    private fun TapScript.toEntity(createdAt: Long, updatedAt: Long) = ScriptEntity(
        name = name,
        loopMode = loopMode.name,
        loopCount = loopCount,
        globalIntervalMs = globalIntervalMs,
        pressDurationMs = pressDurationMs,
        jitterRadiusPx = jitterRadiusPx,
        jitterIntervalMs = jitterIntervalMs,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    private fun TapPoint.toEntity(scriptId: Long, order: Int) = PointEntity(
        scriptId = scriptId,
        order = order,
        x = x,
        y = y,
        x2 = x2,
        y2 = y2,
        delayMs = delayMs,
        type = type.name,
        pressMs = pressMs,
        swipeMs = swipeMs,
        fingerCount = fingerCount,
    )
}

/** DB type 字段 → ActionType，null/未知回退 CLICK。 */
internal fun String?.toActionType(): ActionType =
    this?.let { runCatching { ActionType.valueOf(it) }.getOrNull() } ?: ActionType.CLICK

object Repos {
    fun repository(context: Context): ScriptRepository =
        ScriptRepository(AppDatabase.get(context).scriptDao())
}
