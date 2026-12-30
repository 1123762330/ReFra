package com.dot.gallery.app.presentation.duplicates

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.MediaStore
import android.util.Size
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.FilterNone
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dot.gallery.core.LocalMediaDistributor
import com.dot.gallery.core.LocalMediaHandler
import com.dot.gallery.core.PendingRemovalScope
import com.dot.gallery.core.duplicates.PhotoSignature
import com.dot.gallery.core.duplicates.SimilarGroup
import com.dot.gallery.core.duplicates.SimilarPhotoEngine
import com.dot.gallery.core.duplicates.SimilarityPreset
import com.dot.gallery.core.presentation.components.ConfirmationSheet
import com.dot.gallery.core.presentation.components.GalleryPageTopBar
import com.dot.gallery.core.presentation.components.GalleryPageTopBarAction
import com.dot.gallery.core.presentation.components.LocalMediaImageRenderer
import com.dot.gallery.core.presentation.components.SheetSummaryTile
import com.dot.gallery.core.presentation.components.SheetTone
import com.dot.gallery.core.presentation.components.rememberScrolledUnderTopBar
import com.dot.gallery.core.presentation.util.LocalHazeState
import com.dot.gallery.core.ui.util.rememberActivityResult
import com.dot.gallery.core.ui.util.rememberAppBottomSheetState
import com.dot.gallery.core.util.SdkCompat
import com.dot.gallery.data.repository.MediaMutationResult
import com.dot.gallery.domain.model.MediaState
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.domain.util.getUri
import com.dot.gallery.domain.util.isCloud
import com.dot.gallery.domain.util.isVideo
import com.dot.gallery.feature.albums.ui.util.formatSizeShort
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val THUMB_LOAD_SIZE = 128

@Composable
fun SimilarPhotosScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val distributor = LocalMediaDistributor.current
    val handler = LocalMediaHandler.current
    val listState = rememberLazyListState()
    val hazeState = LocalHazeState.current
    val confirmState = rememberAppBottomSheetState()

    val mediaState by distributor.timelineMediaFlow.collectAsStateWithLifecycle(
        initialValue = MediaState<UriMedia>()
    )
    val localImages = remember(mediaState.media) {
        mediaState.media.filter { it.id >= 0 && !it.isCloud && !it.isVideo && it.trashed == 0 }
    }
    val mediaById = remember(localImages) { localImages.associateBy { it.id } }

    var preset by remember { mutableStateOf(SimilarityPreset.STANDARD) }
    var signatures by remember { mutableStateOf<List<PhotoSignature>>(emptyList()) }
    var groups by remember { mutableStateOf<List<SimilarGroup>>(emptyList()) }
    // Safe default: never pre-select photos for deletion.
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var pendingDeleteIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    var isScanning by remember { mutableStateOf(false) }
    var scanDone by remember { mutableIntStateOf(0) }
    var scanTotal by remember { mutableIntStateOf(0) }
    var scanJob by remember { mutableStateOf<Job?>(null) }
    var previewMedia by remember { mutableStateOf<UriMedia?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewLoading by remember { mutableStateOf(false) }

    fun applyRemoved(ids: Set<Long>) {
        if (ids.isEmpty()) return
        distributor.markPendingRemoval(ids, PendingRemovalScope.EVERYWHERE)
        signatures = signatures.filterNot { it.id in ids }
        selectedIds = selectedIds - ids
    }

    val deleteResult = rememberActivityResult(
        onResultCanceled = { pendingDeleteIds = emptySet() },
        onResultOk = {
            applyRemoved(pendingDeleteIds)
            pendingDeleteIds = emptySet()
        },
    )

    // Re-cluster instantly when preset or signatures change (no re-decoding needed).
    LaunchedEffect(signatures, preset) {
        groups = withContext(Dispatchers.Default) {
            SimilarPhotoEngine.groupSimilar(signatures, preset)
        }
        val activeIds = groups.flatMapTo(HashSet()) { it.memberIds }
        selectedIds = selectedIds.filterTo(HashSet()) { it in activeIds }
    }

    fun startScan() {
        scanJob?.cancel()
        val snapshot = localImages
        if (snapshot.isEmpty()) return
        scanJob = scope.launch {
            isScanning = true
            scanDone = 0
            scanTotal = snapshot.size
            val existingById = signatures.associateBy { it.id }
            val result = withContext(Dispatchers.IO) {
                val dimensions = queryMediaDimensions(context.contentResolver)
                val out = ArrayList<PhotoSignature>(snapshot.size)
                snapshot.forEachIndexed { idx, item ->
                    if (!isActive) return@withContext emptyList<PhotoSignature>()
                    val cached = existingById[item.id]
                    val sig = if (cached != null && cached.size == item.size && cached.isFavorite == (item.favorite > 0)) {
                        cached
                    } else {
                        computeSignature(context.contentResolver, item, dimensions[item.id])
                    }
                    if (sig != null) out += sig
                    if (idx % 12 == 0 || idx == snapshot.lastIndex) {
                        val progress = idx + 1
                        withContext(Dispatchers.Main) { scanDone = progress }
                    }
                }
                out
            }
            if (isActive) {
                signatures = result
                isScanning = false
            }
        }
    }

    // Decode full-screen preview bitmap so it displays sharp and fills the screen cleanly.
    LaunchedEffect(previewMedia) {
        val target = previewMedia
        previewBitmap?.recycle()
        previewBitmap = null
        if (target == null) {
            previewLoading = false
            return@LaunchedEffect
        }
        previewLoading = true
        val bmp = withContext(Dispatchers.IO) {
            decodePreviewBitmap(context.contentResolver, target)
        }
        if (previewMedia?.id == target.id) {
            previewBitmap = bmp
            previewLoading = false
        } else {
            bmp?.recycle()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            scanJob?.cancel()
            previewBitmap?.recycle()
            previewBitmap = null
        }
    }

    val selectedMedia = remember(selectedIds, mediaById) {
        selectedIds.mapNotNull { mediaById[it] }
    }
    val selectedBytes = remember(selectedMedia) { selectedMedia.sumOf { it.size } }
    val canTrash = SdkCompat.supportsTrash

    Scaffold(
        topBar = {
            GalleryPageTopBar(
                title = "相似照片",
                count = groups.size.takeIf { it > 0 }?.toString(),
                hazeState = hazeState,
                scrolled = rememberScrolledUnderTopBar(listState),
                actions = {
                    GalleryPageTopBarAction(
                        icon = if (isScanning) Icons.Outlined.Close else Icons.Outlined.Refresh,
                        contentDescription = if (isScanning) "取消扫描" else "重新扫描",
                        onClick = {
                            if (isScanning) {
                                scanJob?.cancel()
                                isScanning = false
                            } else {
                                startScan()
                            }
                        },
                    )
                },
            )
        },
        bottomBar = {
            if (selectedMedia.isNotEmpty()) {
                Surface(
                    tonalElevation = 3.dp,
                    shadowElevation = 6.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "已选 ${selectedMedia.size} 张",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = formatSizeShort(selectedBytes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { selectedIds = emptySet() }) {
                            Text("清空")
                        }
                        Button(onClick = { scope.launch { confirmState.show() } }) {
                            Icon(Icons.Outlined.DeleteOutline, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (canTrash) "移至回收站" else "删除")
                        }
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(hazeState)
                .padding(top = padding.calculateTopPadding()),
        ) {
            // Threshold selector chips (instant re-grouping from cached signatures).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SimilarityPreset.entries.forEach { option ->
                    FilterChip(
                        selected = preset == option,
                        onClick = { preset = option },
                        label = { Text(option.label) },
                    )
                }
            }

            if (isScanning) {
                Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(
                            text = "正在分析相似照片 (pHash + SSIM)：$scanDone / $scanTotal",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { if (scanTotal > 0) (scanDone.toFloat() / scanTotal).coerceIn(0f, 1f) else 0f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            // Action row: explicit scan button + one-tap select extras (keep best copy).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        if (isScanning) {
                            scanJob?.cancel()
                            isScanning = false
                        } else {
                            startScan()
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = if (isScanning) Icons.Outlined.Close else Icons.Outlined.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (isScanning) "取消扫描"
                        else if (signatures.isEmpty()) "开始扫描 (${localImages.size} 张)"
                        else "重新扫描",
                    )
                }
                if (groups.isNotEmpty() && !isScanning) {
                    FilledTonalButton(
                        onClick = {
                            val extras = groups.flatMapTo(HashSet()) { g ->
                                g.memberIds.filter { it != g.recommendedKeepId && it in mediaById }
                            }
                            selectedIds = extras
                        },
                    ) {
                        Icon(Icons.Outlined.DoneAll, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("一键勾选")
                    }
                }
            }

            if (groups.isEmpty() && !isScanning) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.FilterNone,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = if (signatures.isEmpty()) "点击上方「开始扫描」查找相似照片" else "未发现符合当前阈值的相似照片",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "采用 pHash 初筛 + SSIM 二次精排，不会自动删除；扫描后可点「一键勾选」仅保留最优图片。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                val sigById = remember(signatures) { signatures.associateBy { it.id } }
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 4.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "hint") {
                        Text(
                            text = "共 ${groups.size} 组相似照片 · 默认不勾选任何项，标记「推荐保留」仅为分辨率/画质参考。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(groups, key = { it.id }) { group ->
                        val members = group.memberIds.mapNotNull { mediaById[it] }
                        if (members.size >= 2) {
                            SimilarGroupCard(
                                group = group,
                                members = members,
                                sigById = sigById,
                                selectedIds = selectedIds,
                                onToggle = { id ->
                                    selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                                },
                                onPreview = { media -> previewMedia = media },
                            )
                        }
                    }
                }
            }
        }
    }

    ConfirmationSheet(
        state = confirmState,
        title = if (canTrash) "将 ${selectedMedia.size} 张照片移至回收站？" else "删除 ${selectedMedia.size} 张照片？",
        summary = "此操作仅作用于你手动勾选的照片，不会自动清理未勾选项目。",
        confirmText = if (canTrash) "移至回收站" else "删除",
        icon = Icons.Outlined.FilterNone,
        tone = if (canTrash) SheetTone.Primary else SheetTone.Error,
        confirmIcon = Icons.Outlined.DeleteOutline,
        details = {
            SheetSummaryTile(title = "共 ${selectedMedia.size} 张 · ${formatSizeShort(selectedBytes)}")
        },
        onConfirm = {
            if (selectedMedia.isEmpty()) return@ConfirmationSheet
            scope.launch {
                val ids = selectedMedia.mapTo(HashSet()) { it.id }
                val res = if (canTrash) {
                    handler.trashMedia(deleteResult, selectedMedia, true)
                } else {
                    handler.deleteMedia(deleteResult, selectedMedia)
                }
                when (res) {
                    MediaMutationResult.COMPLETED -> applyRemoved(ids)
                    MediaMutationResult.REQUEST_LAUNCHED -> pendingDeleteIds = ids
                    MediaMutationResult.FAILED -> Unit
                }
            }
        },
    )

    previewMedia?.let { media ->
        val isSelected = media.id in selectedIds
        var scale by remember(media.id) { mutableFloatStateOf(1f) }
        var offsetX by remember(media.id) { mutableFloatStateOf(0f) }
        var offsetY by remember(media.id) { mutableFloatStateOf(0f) }
        Dialog(
            onDismissRequest = { previewMedia = null },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim)
                    .pointerInput(media.id) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 5f)
                            scale = newScale
                            if (newScale > 1f) {
                                offsetX += pan.x
                                offsetY += pan.y
                            } else {
                                offsetX = 0f
                                offsetY = 0f
                            }
                        }
                    },
            ) {
                when {
                    previewLoading -> {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    }
                    previewBitmap != null -> {
                        Image(
                            bitmap = previewBitmap!!.asImageBitmap(),
                            contentDescription = media.label,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offsetX,
                                    translationY = offsetY,
                                ),
                        )
                    }
                    else -> {
                        LocalMediaImageRenderer.current.RenderImage(
                            modifier = Modifier.fillMaxSize(),
                            model = media.getUri(),
                            contentScale = ContentScale.Fit,
                            contentDescription = media.label,
                            signature = media,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = media.label,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${media.albumLabel} · ${formatSizeShort(media.size)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.8f),
                        )
                    }
                    IconButton(onClick = { previewMedia = null }) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "关闭",
                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            selectedIds = if (isSelected) selectedIds - media.id else selectedIds + media.id
                        },
                    ) {
                        Text(if (isSelected) "取消勾选" else "勾选此照片")
                    }
                    TextButton(onClick = { previewMedia = null }) {
                        Text("关闭", color = MaterialTheme.colorScheme.inverseOnSurface)
                    }
                }
            }
        }
    }
}

@Composable
private fun SimilarGroupCard(
    group: SimilarGroup,
    members: List<UriMedia>,
    sigById: Map<Long, PhotoSignature>,
    selectedIds: Set<Long>,
    onToggle: (Long) -> Unit,
    onPreview: (UriMedia) -> Unit,
) {
    val pct = (group.similarity * 100.0).roundToInt().coerceIn(0, 100)
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "相似组 · ${members.size} 张",
                    style = MaterialTheme.typography.titleSmall,
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = "相似度 $pct%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                members.forEach { media ->
                    val selected = media.id in selectedIds
                    val recommended = media.id == group.recommendedKeepId
                    val sig = sigById[media.id]
                    val resText = if (sig != null && sig.width > 0 && sig.height > 0) {
                        "${sig.width}×${sig.height}"
                    } else ""
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        border = if (selected) {
                            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                        } else null,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.width(128.dp).clickable { onToggle(media.id) },
                    ) {
                        Column {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)),
                            ) {
                                LocalMediaImageRenderer.current.RenderImage(
                                    modifier = Modifier.fillMaxSize(),
                                    model = media.getUri(),
                                    contentScale = ContentScale.Crop,
                                    contentDescription = media.label,
                                    signature = media,
                                )
                                if (recommended) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.92f),
                                        modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                                    ) {
                                        Text(
                                            text = "推荐保留",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(6.dp)
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (selected) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f)
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Outlined.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onPreview(media) },
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(28.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.OpenInFull,
                                        contentDescription = "预览大图",
                                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f), CircleShape)
                                            .padding(2.dp),
                                    )
                                }
                            }
                            Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                                Text(
                                    text = listOf(resText, formatSizeShort(media.size)).filter { it.isNotEmpty() }.joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = media.albumLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun queryMediaDimensions(resolver: ContentResolver): Map<Long, Pair<Int, Int>> {
    val result = HashMap<Long, Pair<Int, Int>>()
    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.WIDTH,
        MediaStore.Images.Media.HEIGHT,
    )
    runCatching {
        resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, null, null, null)?.use { c ->
            val idIdx = c.getColumnIndex(MediaStore.Images.Media._ID)
            val wIdx = c.getColumnIndex(MediaStore.Images.Media.WIDTH)
            val hIdx = c.getColumnIndex(MediaStore.Images.Media.HEIGHT)
            if (idIdx < 0 || wIdx < 0 || hIdx < 0) return@use
            while (c.moveToNext()) {
                val id = c.getLong(idIdx)
                val w = c.getInt(wIdx)
                val h = c.getInt(hIdx)
                if (w > 0 && h > 0) result[id] = w to h
            }
        }
    }
    return result
}

private fun computeSignature(
    resolver: ContentResolver,
    media: UriMedia,
    knownDims: Pair<Int, Int>?,
): PhotoSignature? {
    val uri = media.getUri()
    val rawBitmap = runCatching {
        resolver.loadThumbnail(uri, Size(THUMB_LOAD_SIZE, THUMB_LOAD_SIZE), null)
    }.getOrNull() ?: runCatching {
        resolver.openInputStream(uri)?.use { stream ->
            val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
            BitmapFactory.decodeStream(stream, null, opts)
        }
    }.getOrNull() ?: return null

    var scaled: Bitmap? = null
    return try {
        val w = knownDims?.first ?: rawBitmap.width
        val h = knownDims?.second ?: rawBitmap.height
        val aspect = if (h > 0) w.toFloat() / h.toFloat() else 0f

        val size = SimilarPhotoEngine.LUMA_SIZE
        val argb = if (rawBitmap.config == Bitmap.Config.ARGB_8888) rawBitmap else {
            rawBitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        }
        scaled = Bitmap.createScaledBitmap(argb, size, size, true)
        if (argb !== rawBitmap && argb !== scaled) argb.recycle()

        val pixels = IntArray(size * size)
        scaled.getPixels(pixels, 0, size, 0, 0, size, size)
        val luma = ByteArray(pixels.size) { i ->
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            ((0.299 * r + 0.587 * g + 0.114 * b).toInt().coerceIn(0, 255)).toByte()
        }
        PhotoSignature(
            id = media.id,
            pHash = SimilarPhotoEngine.computePHash(luma),
            aspectRatio = aspect,
            luma = luma,
            width = w,
            height = h,
            size = media.size,
            isFavorite = media.favorite > 0,
            mimeType = media.mimeType,
        )
    } catch (_: Throwable) {
        null
    } finally {
        if (scaled != null && scaled !== rawBitmap) scaled.recycle()
        rawBitmap.recycle()
    }
}

private fun decodePreviewBitmap(resolver: ContentResolver, media: UriMedia): Bitmap? = runCatching {
    val uri = media.getUri()
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
    var sample = 1
    while (maxSide / sample > 2048) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
}.getOrNull()
