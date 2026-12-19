package top.sogrey.tappilot.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ScriptDao {

    @Query("SELECT * FROM scripts ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ScriptEntity>>

    @Transaction
    @Query("SELECT * FROM scripts WHERE id = :id")
    suspend fun getWithPoints(id: Long): ScriptWithPoints?

    @Query("SELECT * FROM scripts WHERE id = :id")
    suspend fun getById(id: Long): ScriptEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertScript(script: ScriptEntity): Long

    @Update
    suspend fun updateScript(script: ScriptEntity)

    @Delete
    suspend fun deleteScript(script: ScriptEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPoints(points: List<PointEntity>): List<Long>

    @Query("DELETE FROM points WHERE scriptId = :scriptId")
    suspend fun clearPoints(scriptId: Long)

    @Query("SELECT COUNT(*) FROM points WHERE scriptId = :scriptId")
    suspend fun countPoints(scriptId: Long): Int

    @Query("SELECT COUNT(*) FROM scripts")
    suspend fun countScripts(): Int
}

@Dao
interface PointDao {

    @Query("SELECT * FROM points WHERE scriptId = :scriptId ORDER BY `order` ASC")
    suspend fun pointsOf(scriptId: Long): List<PointEntity>

    @Update
    suspend fun update(point: PointEntity)

    @Delete
    suspend fun delete(point: PointEntity)

    @Insert
    suspend fun insertAll(points: List<PointEntity>): List<Long>

    @Query("DELETE FROM points WHERE scriptId = :scriptId")
    suspend fun clearOf(scriptId: Long)

    /** 脚本内点位重排：全删全插（点位少，成本低，语义简单）。 */
    @Transaction
    suspend fun replacePoints(scriptId: Long, points: List<PointEntity>): List<Long> {
        clearOf(scriptId)
        return insertAll(points.map { it.copy(id = 0, scriptId = scriptId) })
    }
}
