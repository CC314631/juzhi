package com.pulenge.plotcanvas.persistence.room

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith

/** Creates a durable, non-destructive fixture for manual M6A save/restore checks. */
@RunWith(AndroidJUnit4::class)
class M6AProjectFixtureTest {
    @Test
    fun createReusableDemoProject() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = PlotCanvasDatabase.create(context)
        val sql = database.openHelper.writableDatabase
        sql.execSQL(
            "INSERT OR IGNORE INTO projects(projectId,name,createdAtEpochMillis,updatedAtEpochMillis,deletionState,manualSortPosition,thumbnailRevision) VALUES(?,?,?,?,?,?,?)",
            arrayOf<Any>(DEMO_PROJECT_ID, "M6A 持久化验收项目", 0L, 0L, "Active", 0L, 0L),
        )
        sql.execSQL(
            "INSERT OR IGNORE INTO boards(boardId,projectId,offsetX,offsetY,scale,nextNodeIdValue,nextEdgeIdValue) VALUES(?,?,?,?,?,?,?)",
            arrayOf<Any>(DEMO_BOARD_ID, DEMO_PROJECT_ID, 0.0, 0.0, 1.0, 1L, 1L),
        )
        database.close()
    }

    companion object {
        const val DEMO_PROJECT_ID = "m6a-demo-project"
        private const val DEMO_BOARD_ID = "m6a-demo-board"
    }
}
