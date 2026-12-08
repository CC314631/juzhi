package com.pulenge.plotcanvas.project

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectCatalogModelsTest {
    @Test
    fun projectNameIsTrimmedBeforePersistence() {
        assertEquals("故事设定", normalizedProjectName("  故事设定  "))
        assertTrue(normalizedProjectName("   ").isBlank())
    }

    @Test
    fun sortModesRemainExplicitStableValues() {
        assertEquals(listOf(ProjectSortMode.RecentEdited, ProjectSortMode.Manual), ProjectSortMode.entries)
    }
}
