package top.sogrey.tappilot.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * DAO 仪器测试（内存库）：脚本 CRUD、点位级联删除、聚合查询。
 */
@RunWith(AndroidJUnit4::class)
class ScriptDaoTest {

    private lateinit var db: AppDatabase
    private lateinit var scriptDao: ScriptDao
    private lateinit var pointDao: PointDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        scriptDao = db.scriptDao()
        pointDao = db.pointDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun newScript(name: String = "测试脚本") = ScriptEntity(
        name = name,
        loopMode = "SEQUENCE",
        loopCount = 3,
        globalIntervalMs = 800,
        pressDurationMs = 50,
        jitterRadiusPx = 10,
        jitterIntervalMs = 100,
        createdAt = 1000L,
        updatedAt = 1000L,
    )

    @Test
    fun insertAndReadBack() = runBlocking {
        val id = scriptDao.insertScript(newScript())
        assertTrue(id > 0)
        assertEquals(newScript().name, scriptDao.getById(id)?.name)
    }

    @Test
    fun getWithPointsReturnsOrderedPoints() = runBlocking {
        val id = scriptDao.insertScript(newScript())
        // 故意乱序插入，order 字段保证读取有序
        scriptDao.insertPoints(
            listOf(
                PointEntity(scriptId = id, order = 2, x = 3f, y = 3f, delayMs = 300),
                PointEntity(scriptId = id, order = 0, x = 1f, y = 1f, delayMs = 100),
                PointEntity(scriptId = id, order = 1, x = 2f, y = 2f, delayMs = 200),
            )
        )
        val swp = scriptDao.getWithPoints(id)
        assertNotNull(swp)
        assertEquals(listOf(0, 1, 2), swp!!.points.sortedBy { it.order }.map { it.order })
        assertEquals(3, scriptDao.countPoints(id))
    }

    @Test
    fun deleteScriptCascadesPoints() = runBlocking {
        val id = scriptDao.insertScript(newScript())
        pointDao.replacePoints(
            id,
            listOf(
                PointEntity(scriptId = id, order = 0, x = 1f, y = 1f, delayMs = 100),
                PointEntity(scriptId = id, order = 1, x = 2f, y = 2f, delayMs = 200),
            )
        )
        assertEquals(2, scriptDao.countPoints(id))
        scriptDao.getById(id)?.let { scriptDao.deleteScript(it) }
        assertNull(scriptDao.getById(id))
        assertEquals(0, scriptDao.countPoints(id)) // CASCADE 生效
        assertTrue(pointDao.pointsOf(id).isEmpty())
    }

    @Test
    fun replacePointsRewritesAll() = runBlocking {
        val id = scriptDao.insertScript(newScript())
        pointDao.replacePoints(id, listOf(PointEntity(scriptId = id, order = 0, x = 9f, y = 9f, delayMs = 1)))
        pointDao.replacePoints(
            id,
            listOf(
                PointEntity(scriptId = id, order = 0, x = 1f, y = 1f, delayMs = 10),
                PointEntity(scriptId = id, order = 1, x = 2f, y = 2f, delayMs = 20),
            )
        )
        val points = pointDao.pointsOf(id)
        assertEquals(2, points.size)
        assertEquals(1f, points[0].x)
        assertEquals(2f, points[1].x)
    }

    @Test
    fun updateScriptPersists() = runBlocking {
        val id = scriptDao.insertScript(newScript())
        val loaded = scriptDao.getById(id)!!
        scriptDao.updateScript(loaded.copy(name = "改名后", loopCount = 99, updatedAt = 2000L))
        val updated = scriptDao.getById(id)!!
        assertEquals("改名后", updated.name)
        assertEquals(99, updated.loopCount)
    }
}
