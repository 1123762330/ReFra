package com.dot.gallery.app.presentation.ignored

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dot.gallery.core.LocalMediaDistributor
import com.dot.gallery.core.presentation.components.LocalMediaImageRenderer
import com.dot.gallery.core.ui.settings.rememberPreference
import com.dot.gallery.core.ui.util.rememberAppBottomSheetState
import com.dot.gallery.core.util.MediaStoreBuckets
import com.dot.gallery.data.mediastore.queries.MediaFlow
import com.dot.gallery.domain.model.AlbumState
import com.dot.gallery.domain.model.IgnoredAlbum
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.domain.settings.SettingsKeys
import com.dot.gallery.domain.util.getUri
import com.dot.gallery.domain.util.isVideo
import com.dot.gallery.feature.ignored.ui.IgnoredContent
import com.dot.gallery.feature.ignored.ui.IgnoredRuleEdit
import com.dot.gallery.feature.ignored.ui.IgnoredRuleSheet
import com.dot.gallery.feature.ignored.ui.IgnoredViewModel
import com.dot.gallery.feature.ignored.ui.ruleAlbumIds
import com.dot.gallery.feature.ignored.ui.setup.IgnoredSetupSheet
import com.dot.gallery.feature.ignored.ui.setup.IgnoredSetupViewModel
import com.dot.gallery.feature.ignored.ui.setup.SetupStep
import com.dot.gallery.feature.ignored.ui.showStoppedIgnoring
import com.dot.gallery.injection.injectViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun IgnoredScreen(
    albumsState: State<AlbumState>,
) {
    val context = LocalContext.current
    val distributor = LocalMediaDistributor.current
    val vm = injectViewModel<IgnoredViewModel> { ignoredViewModel }
    val setupVm = injectViewModel<IgnoredSetupViewModel> { ignoredSetupViewModel }
    val state by vm.blacklistState.collectAsStateWithLifecycle()
    val setupUiState by setupVm.uiState.collectAsStateWithLifecycle()
    val setupSheetState = rememberAppBottomSheetState()
    val ruleSheetState = rememberAppBottomSheetState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var selectedRule by remember { mutableStateOf<IgnoredAlbum?>(null) }
    var ignoredMediaIds by rememberPreference(SettingsKeys.ignoredMediaIds)
    var ignoredPhotos by remember { mutableStateOf<List<UriMedia>>(emptyList()) }
    var previewPhoto by remember { mutableStateOf<UriMedia?>(null) }
    var browsingRule by remember { mutableStateOf<IgnoredAlbum?>(null) }
    var browsingPhotos by remember { mutableStateOf<List<UriMedia>>(emptyList()) }

    LaunchedEffect(browsingRule) {
        val rule = browsingRule
        if (rule == null) {
            browsingPhotos = emptyList()
            return@LaunchedEffect
        }
        val targetIds = rule.ruleAlbumIds.toSet()
        browsingPhotos = withContext(Dispatchers.IO) {
            runCatching {
                MediaFlow(
                    contentResolver = context.contentResolver,
                    buckedId = MediaStoreBuckets.MEDIA_STORE_BUCKET_TIMELINE.id,
                    skipBatching = true,
                ).flowData().first().filter { it.albumID in targetIds }
            }.getOrDefault(emptyList())
        }
    }

    // Query raw MediaStore directly because MediaDistributorImpl filters ignoredMediaIds out of timelineMediaFlow.
    LaunchedEffect(ignoredMediaIds) {
        if (ignoredMediaIds.isEmpty()) {
            ignoredPhotos = emptyList()
            previewPhoto = null
            return@LaunchedEffect
        }
        val items = withContext(Dispatchers.IO) {
            runCatching {
                MediaFlow(
                    contentResolver = context.contentResolver,
                    buckedId = MediaStoreBuckets.MEDIA_STORE_BUCKET_TIMELINE.id,
                    skipBatching = true,
                ).flowData().first().filter { it.id.toString() in ignoredMediaIds }
            }.getOrDefault(emptyList())
        }
        ignoredPhotos = items
        previewPhoto = previewPhoto?.takeIf { cur -> items.any { it.id == cur.id } }
    }

    IgnoredContent(
        state = state,
        albumsState = albumsState,
        snackbarHostState = snackbarHostState,
        ignoredPhotosCount = ignoredMediaIds.size,
        onRestoreIgnoredPhotos = {
            distributor.unmarkPendingRemoval(ignoredMediaIds.mapNotNull { it.toLongOrNull() })
            ignoredMediaIds = emptySet()
        },
        ignoredPhotosContent = if (ignoredPhotos.isEmpty()) null else {
            {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ignoredPhotos.chunked(3).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            rowItems.forEach { media ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { previewPhoto = media },
                                ) {
                                    LocalMediaImageRenderer.current.RenderImage(
                                        modifier = Modifier.fillMaxSize(),
                                        model = media.getUri(),
                                        contentScale = ContentScale.Crop,
                                        contentDescription = media.label,
                                        signature = media,
                                    )
                                    if (media.isVideo) {
                                        Icon(
                                            imageVector = Icons.Outlined.PlayArrow,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .padding(6.dp)
                                                .size(20.dp)
                                                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.5f), CircleShape)
                                                .padding(2.dp),
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            distributor.unmarkPendingRemoval(listOf(media.id))
                                            ignoredMediaIds = ignoredMediaIds - media.id.toString()
                                        },
                                        modifier = Modifier.align(Alignment.TopEnd).size(30.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Visibility,
                                            contentDescription = "恢复显示",
                                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                                            modifier = Modifier
                                                .size(20.dp)
                                                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f), CircleShape)
                                                .padding(3.dp),
                                        )
                                    }
                                }
                            }
                            repeat(3 - rowItems.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        },
        onAddClick = {
            setupVm.startNew()
            scope.launch { setupSheetState.show() }
        },
        onAlbumClick = { rule ->
            selectedRule = rule
            scope.launch { ruleSheetState.show() }
        }
    )

    previewPhoto?.let { media ->
        Dialog(
            onDismissRequest = { previewPhoto = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.94f))
                    .clickable { previewPhoto = null },
            ) {
                LocalMediaImageRenderer.current.RenderImage(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    model = media.getUri(),
                    contentScale = ContentScale.Fit,
                    contentDescription = media.label,
                    signature = media,
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 36.dp, start = 20.dp, end = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = media.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = media.albumLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.78f),
                    )
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (media.id.toString() in ignoredMediaIds) {
                        Button(
                            onClick = {
                                distributor.unmarkPendingRemoval(listOf(media.id))
                                ignoredMediaIds = ignoredMediaIds - media.id.toString()
                                previewPhoto = null
                            },
                        ) {
                            Icon(Icons.Outlined.Visibility, null, modifier = Modifier.size(18.dp))
                            Text("  恢复显示")
                        }
                    }
                    TextButton(onClick = { previewPhoto = null }) {
                        Text("关闭", color = MaterialTheme.colorScheme.inverseOnSurface)
                    }
                }
            }
        }
    }

    LaunchedEffect(albumsState.value.albumsWithBlacklisted) {
        setupVm.updateAlbums(albumsState.value.albumsWithBlacklisted)
    }

    IgnoredRuleSheet(
        sheetState = ruleSheetState,
        rule = selectedRule?.let { selected -> state.albums.firstOrNull { it.id == selected.id } ?: selected },
        albums = albumsState.value.albumsWithBlacklisted,
        onEdit = { rule, edit ->
            setupVm.startEdit(
                rule = rule,
                step = if (edit == IgnoredRuleEdit.ALBUMS) SetupStep.CHOOSE else SetupStep.WHERE
            )
            scope.launch { setupSheetState.show() }
        },
        onStopIgnoring = { rule ->
            vm.removeFromBlacklist(rule)
            scope.launch {
                if (snackbarHostState.showStoppedIgnoring(rule)) vm.updateIgnoredAlbum(rule)
            }
        },
        onBrowseAlbums = { rule -> browsingRule = rule },
        onDismiss = { selectedRule = null }
    )

    browsingRule?.let { rule ->
        Dialog(
            onDismissRequest = { browsingRule = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(top = 36.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${rule.matchedAlbums.joinToString().ifEmpty { "已忽略相册" }} (${browsingPhotos.size})",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(onClick = { browsingRule = null }) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭")
                    }
                }
                if (browsingPhotos.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("该规则下暂无可见媒体", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(browsingPhotos, key = { it.id }) { media ->
                            Box(
                                modifier = Modifier
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { previewPhoto = media },
                            ) {
                                LocalMediaImageRenderer.current.RenderImage(
                                    modifier = Modifier.fillMaxSize(),
                                    model = media.getUri(),
                                    contentScale = ContentScale.Crop,
                                    contentDescription = media.label,
                                    signature = media,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    IgnoredSetupSheet(
        sheetState = setupSheetState,
        uiState = setupUiState,
        onAction = setupVm::onAction,
        onDismiss = setupVm::reset,
    )
}
