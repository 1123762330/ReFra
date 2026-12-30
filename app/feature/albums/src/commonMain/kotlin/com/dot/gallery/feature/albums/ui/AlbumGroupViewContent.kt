/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.albums.ui

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dot.gallery.core.LocalMediaDistributor
import com.dot.gallery.core.SettingsEntity
import com.dot.gallery.core.presentation.components.GalleryDetailAction
import com.dot.gallery.core.presentation.components.GalleryDetailCover
import com.dot.gallery.core.presentation.components.GalleryDetailHeader
import com.dot.gallery.core.presentation.components.GalleryDetailTopBar
import com.dot.gallery.core.presentation.components.GalleryPageTopBar
import com.dot.gallery.core.presentation.components.GalleryPageTopBarAction
import com.dot.gallery.core.presentation.components.LocalMediaImageRenderer
import com.dot.gallery.core.presentation.components.galleryDetailTopBarHeight
import com.dot.gallery.core.presentation.components.rememberDetailHeaderCollapsed
import com.dot.gallery.core.presentation.components.rememberScrolledUnderTopBar
import com.dot.gallery.core.presentation.util.LocalHazeState
import com.dot.gallery.core.presentation.util.mediaSharedElement
import com.dot.gallery.core.ui.components.SettingsItem
import com.dot.gallery.core.ui.settings.rememberPreference
import com.dot.gallery.domain.settings.SettingsKeys
import com.dot.gallery.domain.model.Album
import com.dot.gallery.domain.model.AlbumGroup
import com.dot.gallery.domain.model.AlbumGroupWithAlbums
import com.dot.gallery.feature.albums.generated.resources.Res
import com.dot.gallery.feature.albums.generated.resources.detail_album_group
import com.dot.gallery.feature.albums.generated.resources.detail_rename
import com.dot.gallery.feature.albums.generated.resources.group_add_albums
import com.dot.gallery.feature.albums.generated.resources.group_album_count
import com.dot.gallery.feature.albums.generated.resources.group_members_header
import com.dot.gallery.feature.albums.generated.resources.no_groups
import com.dot.gallery.feature.albums.generated.resources.s_items
import com.dot.gallery.feature.albums.ui.components.AlbumComponent
import dev.chrisbanes.haze.hazeSource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * An album group: the detail header (cover, name, album and item counts, Rename and Add albums),
 * then its member albums laid out as a 2-column grid. A long press opens the album's option sheet.
 * The app keeps the MediaStore delete/trash launcher seam via [onMoveAlbumToTrash].
 */
@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalFoundationApi::class)
@Composable
fun AlbumGroupViewContent(
    groupId: Long,
    onAlbumClick: (Album) -> Unit,
    onAlbumLongClick: (Album) -> Unit,
    onMoveAlbumToTrash: (Album) -> Unit,
    onIgnoreAlbum: (Album) -> Unit,
    onRemoveFromGroup: (Album) -> Unit,
    onRenameGroup: (AlbumGroupWithAlbums) -> Unit,
    onAddAlbums: ((groupId: Long) -> Unit)? = null,
    supportsTrash: Boolean = true,
    thumbnailActions: AlbumThumbnailActions? = null,
    sharedTransitionScope: SharedTransitionScope,
    animatedContentScope: AnimatedContentScope,
) {
    val distributor = LocalMediaDistributor.current
    val albumsState by distributor.albumsFlow.collectAsState()

    val isAutoDirectoryGroup = AlbumGroup.isAutoDirectoryGroup(groupId)
    val group = albumsState.albumGroups.find { it.group.id == groupId }
    val groupAlbums = group?.albums ?: emptyList()
    val title = group?.group?.label.orEmpty()

    val hazeState = LocalHazeState.current
    val gridState = rememberLazyGridState()
    val collapsed by rememberDetailHeaderCollapsed(gridState)
    var compactMode by rememberPreference(SettingsKeys.groupDetailCompactMode)
    val albumCount = pluralStringResource(Res.plurals.group_album_count, groupAlbums.size, groupAlbums.size)
    val itemCount = stringResource(Res.string.s_items, (group?.totalCount ?: 0L).toString())
    val groupLabel = stringResource(Res.string.detail_album_group)
    val renameLabel = stringResource(Res.string.detail_rename)
    val addLabel = stringResource(Res.string.group_add_albums)
    val toggleModeAction: @Composable () -> Unit = {
        GalleryPageTopBarAction(
            icon = if (compactMode) Icons.Outlined.ViewAgenda else Icons.Outlined.GridView,
            contentDescription = if (compactMode) "切换为卡片模式" else "切换为紧密平铺",
            onClick = { compactMode = !compactMode },
        )
    }

    if (compactMode) {
        Box(modifier = Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = gridState,
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(hazeState),
                contentPadding = PaddingValues(
                    start = 2.dp,
                    end = 2.dp,
                    top = galleryDetailTopBarHeight() + 2.dp,
                    bottom = 80.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(items = groupAlbums, key = { album -> album.key }) { album ->
                    Box(
                        modifier = Modifier
                            .animateItem()
                            .aspectRatio(1f)
                            .combinedClickable(
                                onClick = { onAlbumClick(album) },
                                onLongClick = { onAlbumLongClick(album) },
                            ),
                    ) {
                        LocalMediaImageRenderer.current.RenderImage(
                            modifier = with(sharedTransitionScope) {
                                Modifier
                                    .fillMaxSize()
                                    .mediaSharedElement(album = album, animatedVisibilityScope = animatedContentScope)
                            },
                            model = album.uri.toString(),
                            contentScale = ContentScale.Crop,
                            contentDescription = album.label,
                            signature = album,
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                                    )
                                )
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            Column {
                                Text(
                                    text = album.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(Res.string.s_items, album.count.toString()),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.85f),
                                )
                            }
                        }
                    }
                }
                if (groupAlbums.isEmpty()) {
                    item(key = "emptyGroup", span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = stringResource(Res.string.no_groups),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                        )
                    }
                }
            }
            GalleryPageTopBar(
                title = title,
                count = "$albumCount · $itemCount",
                hazeState = hazeState,
                scrolled = rememberScrolledUnderTopBar(gridState),
                actions = {
                    toggleModeAction()
                    if (group != null && !isAutoDirectoryGroup) {
                        GalleryPageTopBarAction(
                            icon = Icons.Outlined.DriveFileRenameOutline,
                            contentDescription = renameLabel,
                            onClick = { onRenameGroup(group) },
                        )
                        if (onAddAlbums != null) {
                            GalleryPageTopBarAction(
                                icon = Icons.Outlined.Add,
                                contentDescription = addLabel,
                                onClick = { onAddAlbums(groupId) },
                            )
                        }
                    }
                },
            )
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = gridState,
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(hazeState),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = galleryDetailTopBarHeight(),
                bottom = 16.dp + 64.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                GalleryDetailHeader(
                    title = title,
                    stats = listOf(groupLabel, albumCount, itemCount).joinToString(" · "),
                    cover = {
                        val coverAlbum = groupAlbums.firstOrNull()
                        GalleryDetailCover(
                            model = coverAlbum?.uri?.toString(),
                            signature = coverAlbum,
                            fallbackIcon = Icons.Outlined.PhotoAlbum,
                        )
                    },
                    actions = if (group != null && !isAutoDirectoryGroup) {
                        {
                            GalleryDetailAction(
                                label = renameLabel,
                                icon = Icons.Outlined.DriveFileRenameOutline,
                                onClick = { onRenameGroup(group) },
                            )
                            if (onAddAlbums != null) {
                                GalleryDetailAction(
                                    label = addLabel,
                                    icon = Icons.Outlined.Add,
                                    onClick = { onAddAlbums(groupId) },
                                )
                            }
                        }
                    } else null,
                )
            }
            item(key = "membersHeader", span = { GridItemSpan(maxLineSpan) }) {
                SettingsItem(item = SettingsEntity.Header(title = stringResource(Res.string.group_members_header)))
            }
            items(items = groupAlbums, key = { album -> album.key }) { album ->
                AlbumComponent(
                    modifier = Modifier.animateItem(),
                    thumbnailModifier = with(sharedTransitionScope) {
                        Modifier.mediaSharedElement(album = album, animatedVisibilityScope = animatedContentScope)
                    },
                    album = album,
                    onItemClick = onAlbumClick,
                    onTogglePinClick = onAlbumLongClick,
                    onMoveAlbumToTrash = onMoveAlbumToTrash,
                    onToggleIgnoreClick = onIgnoreAlbum,
                    onRemoveFromGroup = if (isAutoDirectoryGroup) null else onRemoveFromGroup,
                    supportsTrash = supportsTrash,
                    thumbnailActions = thumbnailActions,
                )
            }
            if (groupAlbums.isEmpty()) {
                item(key = "emptyGroup", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = stringResource(Res.string.no_groups),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp),
                    )
                }
            }
        }
        GalleryDetailTopBar(
            title = title,
            count = albumCount,
            collapsed = collapsed,
            hazeState = hazeState,
            actions = toggleModeAction,
            collapsedActions = buildList {
                if (group != null && !isAutoDirectoryGroup) {
                    add {
                        GalleryPageTopBarAction(
                            icon = Icons.Outlined.DriveFileRenameOutline,
                            contentDescription = renameLabel,
                            onClick = { onRenameGroup(group) },
                        )
                    }
                    if (onAddAlbums != null) {
                        add {
                            GalleryPageTopBarAction(
                                icon = Icons.Outlined.Add,
                                contentDescription = addLabel,
                                onClick = { onAddAlbums(groupId) },
                            )
                        }
                    }
                }
            },
        )
    }
}
