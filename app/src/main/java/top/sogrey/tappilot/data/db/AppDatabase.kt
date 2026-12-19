package top.sogrey.tappilot.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ScriptEntity::class, PointEntity::class],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun scriptDao(): ScriptDao
    abstract fun pointDao(): PointDao

    companion object {
        /** v1→v2：points 表加事件类型与滑动/按压/时长字段，旧行默认值即 CLICK。 */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE points ADD COLUMN x2 REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE points ADD COLUMN y2 REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE points ADD COLUMN type TEXT")
                db.execSQL("ALTER TABLE points ADD COLUMN pressMs INTEGER NOT NULL DEFAULT 50")
                db.execSQL("ALTER TABLE points ADD COLUMN swipeMs INTEGER NOT NULL DEFAULT 300")
            }
        }

        /** v2→v3：points 表加多指点击手指数。 */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE points ADD COLUMN fingerCount INTEGER NOT NULL DEFAULT 2")
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "tappilot.db",
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
    }
}
