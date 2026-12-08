package com.pulenge.plotcanvas.persistence.room

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RoomMigration2To3Test {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        PlotCanvasDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrationAddsDefaultCanvasAppearanceWithoutChangingExistingBoard() {
        val name = "m7-migration-test"
        helper.createDatabase(name, 2).apply {
            execSQL("INSERT INTO projects(projectId, name, createdAtEpochMillis, updatedAtEpochMillis, deletionState, manualSortPosition, thumbnailRevision) VALUES('p', '旧项目', 1, 2, 'Active', 0, 0)")
            execSQL("INSERT INTO boards(boardId, projectId, offsetX, offsetY, scale, nextNodeIdValue, nextEdgeIdValue) VALUES('b', 'p', 10.0, -20.0, 1.5, 7, 4)")
            close()
        }
        val database = Room.databaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            PlotCanvasDatabase::class.java,
            name,
        ).addMigrations(PlotCanvasDatabase.MIGRATION_1_2, PlotCanvasDatabase.MIGRATION_2_3).build()
        try {
            database.openHelper.writableDatabase.query("SELECT offsetX, offsetY, scale, nextNodeIdValue, nextEdgeIdValue, paperPreset, showGrid, showAxes FROM boards WHERE boardId = 'b'").use { cursor ->
                cursor.moveToFirst()
                assertEquals(10.0, cursor.getDouble(0), 0.0)
                assertEquals(-20.0, cursor.getDouble(1), 0.0)
                assertEquals(1.5, cursor.getDouble(2), 0.0)
                assertEquals(7L, cursor.getLong(3))
                assertEquals(4L, cursor.getLong(4))
                assertEquals("white", cursor.getString(5))
                assertEquals(0, cursor.getInt(6))
                assertEquals(0, cursor.getInt(7))
            }
        } finally {
            database.close()
        }
    }
}
