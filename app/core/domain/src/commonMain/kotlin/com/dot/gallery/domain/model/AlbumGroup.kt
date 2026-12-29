/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dot.gallery.domain.model

import androidx.compose.runtime.Immutable
import androidx.room3.Entity
import androidx.room3.PrimaryKey

@Entity(tableName = "album_groups")
@Immutable
data class AlbumGroup(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val label: String,
    val timestamp: Long = kotlin.time.Clock.System.now().toEpochMilliseconds()
) {
    companion object {
        /** Negative ids are reserved for virtual groups synthesized from directory paths. */
        fun isAutoDirectoryGroup(id: Long): Boolean = id < 0L

        fun normalizeDirectoryPath(relativePath: String): String =
            relativePath.replace('\\', '/').trim('/')

        fun topLevelDirectory(relativePath: String): String? {
            val normalized = normalizeDirectoryPath(relativePath)
            if (normalized.isEmpty()) return null
            return normalized.substringBefore('/').takeIf { it.isNotBlank() }
        }

        fun directoryGroupId(key: String): Long {
            var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
            for (ch in key.lowercase()) {
                hash = hash xor ch.code.toLong()
                hash *= 1099511628211L
            }
            val positive = hash and Long.MAX_VALUE
            return if (positive == 0L) -1L else -positive
        }

        private fun matchesPrefix(normalizedAlbumPath: String, normalizedPrefix: String): Boolean {
            val a = normalizedAlbumPath.lowercase()
            val p = normalizedPrefix.lowercase()
            return a == p || a.startsWith("$p/")
        }

        /**
         * Distinct parent directory paths derived from [albums], with the count of albums under
         * each path. Keeps any path in [selectedPaths] so the user can always unselect it.
         */
        fun candidateParentPaths(
            albums: List<Album>,
            selectedPaths: Set<String> = emptySet(),
        ): List<Pair<String, Int>> {
            val displayByKey = linkedMapOf<String, String>()
            val countsByKey = linkedMapOf<String, Int>()
            val normalizedAlbums = albums.mapNotNull { album ->
                normalizeDirectoryPath(album.relativePath).takeIf { it.isNotEmpty() }
            }
            for (albumPath in normalizedAlbums) {
                val parts = albumPath.split('/')
                // Strict ancestors are always parent candidates; include self only if it exists alone
                // when user selected it (handled below via selectedPaths).
                for (depth in 1 until parts.size) {
                    val ancestor = parts.subList(0, depth).joinToString("/")
                    val key = ancestor.lowercase()
                    displayByKey.getOrPut(key) { ancestor }
                }
            }
            for (raw in selectedPaths) {
                val norm = normalizeDirectoryPath(raw)
                if (norm.isNotEmpty()) {
                    displayByKey.getOrPut(norm.lowercase()) { norm }
                }
            }
            for ((key, display) in displayByKey) {
                countsByKey[key] = normalizedAlbums.count { matchesPrefix(it, display) }
            }
            return displayByKey.entries
                .map { (key, display) -> display to (countsByKey[key] ?: 0) }
                .sortedBy { it.first.lowercase() }
        }

        /**
         * Groups albums under user-selected parent paths using longest-prefix matching.
         * Selected paths are honored even when only 1 album currently matches.
         */
        fun customDirectoryGroups(
            albums: List<Album>,
            parentPaths: Set<String>,
        ): Pair<List<AlbumGroupWithAlbums>, Set<Long>> {
            val normalizedPrefixes = parentPaths
                .map { normalizeDirectoryPath(it) }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }
                .sortedByDescending { it.length }
            if (normalizedPrefixes.isEmpty()) return emptyList<AlbumGroupWithAlbums>() to emptySet()

            val grouped = linkedMapOf<String, Pair<String, MutableList<Album>>>()
            val groupedIds = hashSetOf<Long>()
            for (album in albums) {
                val albumPath = normalizeDirectoryPath(album.relativePath)
                if (albumPath.isEmpty()) continue
                val matched = normalizedPrefixes.firstOrNull { matchesPrefix(albumPath, it) } ?: continue
                val key = matched.lowercase()
                grouped.getOrPut(key) { matched to mutableListOf() }.second.add(album)
                groupedIds += album.id
            }
            val groups = grouped.entries.map { (key, entry) ->
                val (fullPath, members) = entry
                AlbumGroupWithAlbums(
                    group = AlbumGroup(
                        id = directoryGroupId("custom:$key"),
                        label = fullPath.substringAfterLast('/'),
                        timestamp = members.maxOf { it.timestamp },
                    ),
                    albums = members,
                )
            }.sortedBy { it.group.label.lowercase() }
            return groups to groupedIds
        }

        /** Groups local albums sharing the same top-level directory (2+ albums per folder). */
        fun autoDirectoryGroups(albums: List<Album>): Pair<List<AlbumGroupWithAlbums>, Set<Long>> {
            val grouped = linkedMapOf<String, Pair<String, MutableList<Album>>>()
            for (album in albums) {
                val topDir = topLevelDirectory(album.relativePath) ?: continue
                val key = topDir.lowercase()
                grouped.getOrPut(key) { topDir to mutableListOf() }.second.add(album)
            }
            val groups = mutableListOf<AlbumGroupWithAlbums>()
            val groupedIds = hashSetOf<Long>()
            for ((key, entry) in grouped) {
                val (label, members) = entry
                if (members.size < 2) continue
                groups += AlbumGroupWithAlbums(
                    group = AlbumGroup(
                        id = directoryGroupId(key),
                        label = label,
                        timestamp = members.maxOf { it.timestamp },
                    ),
                    albums = members,
                )
                members.forEach { groupedIds += it.id }
            }
            groups.sortBy { it.group.label.lowercase() }
            return groups to groupedIds
        }
    }
}
