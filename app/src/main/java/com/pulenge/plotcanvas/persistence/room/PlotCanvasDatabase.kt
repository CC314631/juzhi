package com.pulenge.plotcanvas.persistence.room

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.RoomDatabase

@Database(
    entities = [ProjectEntity::class, BoardEntity::class, PlotNodeEntity::class, PlotEdgeEntity::class, ProjectHomeSettingsEntity::class, ProjectThumbnailEntity::class],
    version = 3,
    exportSchema = true,
)
abstract class PlotCanvasDatabase : RoomDatabase() {
    abstract fun projectCatalogDao(): ProjectCatalogDao
    abstract fun boardSnapshotDao(): BoardSnapshotDao
    abstract fun projectExchangeDao(): ProjectExchangeDao

    companion object {
        const val DATABASE_NAME = "plot-canvas.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("CREATE TABLE IF NOT EXISTS project_home_settings (singletonId INTEGER NOT NULL, sortMode TEXT NOT NULL, PRIMARY KEY(singletonId))")
                database.execSQL("INSERT OR IGNORE INTO project_home_settings(singletonId, sortMode) VALUES(0, 'RecentEdited')")
                database.execSQL("CREATE TABLE IF NOT EXISTS project_thumbnails (projectId TEXT NOT NULL, revision INTEGER NOT NULL, png BLOB NOT NULL, PRIMARY KEY(projectId), FOREIGN KEY(projectId) REFERENCES projects(projectId) ON DELETE CASCADE)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_projects_deletionState_updatedAtEpochMillis ON projects(deletionState, updatedAtEpochMillis)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE boards ADD COLUMN paperPreset TEXT NOT NULL DEFAULT 'white'")
                database.execSQL("ALTER TABLE boards ADD COLUMN showGrid INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE boards ADD COLUMN showAxes INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun create(context: Context): PlotCanvasDatabase = Room.databaseBuilder(
            context.applicationContext,
            PlotCanvasDatabase::class.java,
            DATABASE_NAME,
        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3)
            .build()
    }
}
