package com.sportcamhud.core

import com.sportcamhud.core.export.ProjectCuts
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ProjectCutsTest {
    @Test fun middleCutsKeepBothSides() {
        assertEquals(listOf(0L to 1000L, 3000L to 6000L, 7000L to 10000L),
            ProjectCuts.kept(listOf(1000L to 3000L,7000L to 6000L),10000L))
    }
    @Test fun overlapAndAdjacentCutsMerge() {
        assertEquals(listOf(100L to 500L),ProjectCuts.normalize(listOf(100L to 200L,150L to 400L,400L to 500L),1000L))
        assertTrue(ProjectCuts.kept(listOf(-5L to 1001L),1000L).isEmpty())
    }
    @Test fun cutAcrossChapters() {
        val range = 8000L to 13000L
        assertEquals(8000L to 10000L,ProjectCuts.local(range,0L,10000L))
        assertEquals(0L to 3000L,ProjectCuts.local(range,10000L,10000L))
        assertNull(ProjectCuts.local(range,20000L,10000L))
    }
    @org.junit.jupiter.api.Test
    fun `preview snaps past removed ranges and retains original source offsets`() {
        val retained = listOf(100L to 500L, 800L to 1000L, 1500L to 2000L)
        org.junit.jupiter.api.Assertions.assertEquals(0 to 0L, ProjectCuts.locateKept(retained, 0L))
        org.junit.jupiter.api.Assertions.assertEquals(0 to 150L, ProjectCuts.locateKept(retained, 250L))
        org.junit.jupiter.api.Assertions.assertEquals(1 to 0L, ProjectCuts.locateKept(retained, 500L))
        org.junit.jupiter.api.Assertions.assertEquals(1 to 0L, ProjectCuts.locateKept(retained, 700L))
        org.junit.jupiter.api.Assertions.assertEquals(2 to 200L, ProjectCuts.locateKept(retained, 1700L))
        org.junit.jupiter.api.Assertions.assertEquals(2 to 499L, ProjectCuts.locateKept(retained, 2500L))
        org.junit.jupiter.api.Assertions.assertNull(ProjectCuts.locateKept(emptyList(), 0L))
    }
}
