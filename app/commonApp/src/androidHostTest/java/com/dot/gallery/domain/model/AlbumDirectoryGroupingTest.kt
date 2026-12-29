package com.dot.gallery.domain.model

import com.dot.gallery.domain.uri.parseUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumDirectoryGroupingTest {

    private fun album(id: Long, label: String, relativePath: String, timestamp: Long = id) = Album(
        id = id,
        label = label,
        uri = parseUri("content://media/external/images/media/$id"),
        pathToThumbnail = "/storage/emulated/0/${relativePath.trim('/')}/img.jpg",
        relativePath = relativePath,
        timestamp = timestamp,
    )

    @Test
    fun `topLevelDirectory normalizes slashes and rejects empty or root`() {
        assertNull(AlbumGroup.topLevelDirectory(""))
        assertNull(AlbumGroup.topLevelDirectory("   /  "))
        assertEquals("DCIM", AlbumGroup.topLevelDirectory("DCIM/Camera/"))
        assertEquals("Pictures", AlbumGroup.topLevelDirectory("/Pictures/Travel/2026/"))
        assertEquals("Pictures", AlbumGroup.topLevelDirectory("Pictures\\WeChat\\"))
    }

    @Test
    fun `directoryGroupId is deterministic negative and case-insensitive`() {
        val a = AlbumGroup.directoryGroupId("Pictures")
        val b = AlbumGroup.directoryGroupId("pictures")
        assertEquals(a, b)
        assertTrue(AlbumGroup.isAutoDirectoryGroup(a))
        assertFalse(AlbumGroup.isAutoDirectoryGroup(1L))
    }

    @Test
    fun `autoDirectoryGroups merges 2+ albums sharing top-level dir and leaves singletons`() {
        val albums = listOf(
            album(1, "Camera", "DCIM/Camera/", timestamp = 10),
            album(2, "Screenshots", "DCIM/Screenshots/", timestamp = 20),
            album(3, "WeChat", "pictures/WeChat/", timestamp = 30),
            album(4, "2026", "Pictures/Travel/2026/", timestamp = 40),
            album(5, "Download", "Download/", timestamp = 50),
            album(6, "Root", "", timestamp = 60),
        )
        val (groups, groupedIds) = AlbumGroup.autoDirectoryGroups(albums)
        assertEquals(listOf("DCIM", "pictures"), groups.map { it.group.label })
        assertEquals(setOf(1L, 2L, 3L, 4L), groupedIds)
        assertEquals(listOf(1L, 2L), groups[0].albums.map { it.id })
        assertEquals(20L, groups[0].group.timestamp)
        assertEquals(listOf(3L, 4L), groups[1].albums.map { it.id })
        assertEquals(40L, groups[1].group.timestamp)
    }

    @Test
    fun `candidateParentPaths extracts strict ancestors with album counts and keeps selected`() {
        val albums = listOf(
            album(1, "Camera", "DCIM/Camera/"),
            album(2, "Screenshots", "DCIM/Screenshots/"),
            album(3, "2025", "Pictures/Travel/2025/"),
            album(4, "2026", "Pictures/Travel/2026/"),
            album(5, "WeChat", "Pictures/WeChat/"),
            album(6, "Download", "Download/"),
        )
        val candidates = AlbumGroup.candidateParentPaths(
            albums = albums,
            selectedPaths = setOf("OldFolder/Sub"),
        )
        assertEquals(
            listOf(
                "DCIM" to 2,
                "OldFolder/Sub" to 0,
                "Pictures" to 3,
                "Pictures/Travel" to 2,
            ),
            candidates,
        )
    }

    @Test
    fun `customDirectoryGroups uses longest prefix match with path boundary safety`() {
        val albums = listOf(
            album(1, "WeChat", "Pictures/WeChat/", timestamp = 10),
            album(2, "2025", "Pictures/Travel/2025/", timestamp = 20),
            album(3, "2026", "Pictures/Travel/2026/", timestamp = 30),
            album(4, "Other", "Pic/Other/", timestamp = 40),
        )
        val (groups, groupedIds) = AlbumGroup.customDirectoryGroups(
            albums = albums,
            parentPaths = setOf("Pictures", "Pictures/Travel", "Pic"),
        )
        assertEquals(listOf("Pic", "Pictures", "Travel"), groups.map { it.group.label })
        assertEquals(setOf(1L, 2L, 3L, 4L), groupedIds)
        assertEquals(listOf(4L), groups[0].albums.map { it.id })
        assertEquals(listOf(1L), groups[1].albums.map { it.id })
        assertEquals(listOf(2L, 3L), groups[2].albums.map { it.id })
        assertTrue(groups.all { AlbumGroup.isAutoDirectoryGroup(it.group.id) })
    }
}
