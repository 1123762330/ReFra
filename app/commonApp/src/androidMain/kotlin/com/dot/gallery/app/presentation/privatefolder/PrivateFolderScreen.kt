/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.app.presentation.privatefolder

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderSpecial
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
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
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dot.gallery.core.LocalEventHandler
import com.dot.gallery.core.Settings.Misc.rememberGridSize
import com.dot.gallery.core.navigate
import com.dot.gallery.core.navigateUp
import com.dot.gallery.core.presentation.components.GalleryPageTopBar
import com.dot.gallery.core.presentation.components.GalleryPageTopBarAction
import com.dot.gallery.core.presentation.components.LocalMediaImageRenderer
import com.dot.gallery.core.presentation.components.SelectionSheet
import com.dot.gallery.core.presentation.util.LocalHazeState
import com.dot.gallery.core.presentation.util.Screen
import com.dot.gallery.core.sandbox.PrivateFolderManager
import com.dot.gallery.data.model.MediaMetadataState
import com.dot.gallery.feature.vault.domain.model.GateMode
import com.dot.gallery.feature.vault.domain.model.VaultAuthType
import com.dot.gallery.feature.vault.domain.model.VaultGateAction
import com.dot.gallery.feature.vault.domain.model.VerifyResult
import com.dot.gallery.feature.vault.domain.util.VaultGatePolicy
import com.dot.gallery.feature.vault.privatefolder.PrivateFolderViewModel
import com.dot.gallery.feature.vault.ui.PrivateFolderContent
import com.dot.gallery.feature.vault.ui.components.VaultDeviceAuthBridge
import com.dot.gallery.feature.vault.ui.components.VaultPasswordUnlockDialog
import com.dot.gallery.feature.vault.utils.VaultPasswordManager
import com.dot.gallery.feature.vault.utils.rememberBiometricState
import com.dot.gallery.generated.resources.Res
import com.dot.gallery.generated.resources.private_folder_unlock
import com.dot.gallery.generated.resources.private_folder_unlock_subtitle
import com.dot.gallery.injection.injectViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import java.io.File
import java.util.Locale

private val MEDIA_EXTENSIONS = setOf(
    "jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "gif", "bmp", "dng", "raw",
    "mp4", "mkv", "mov", "avi", "webm", "3gp", "m4v",
)
private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "mov", "avi", "webm", "3gp", "m4v")

/**
 * Multi-folder private hub behind a memory-only auth gate:
 * - Supports the SAF-picked private folder plus any number of local album directories hidden via `.nomedia`.
 * - Every folder renders a compact flat grid with no date headers.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun PrivateFolderScreen(
    paddingValues: PaddingValues,
    isScrolling: MutableState<Boolean>,
    metadataState: State<MediaMetadataState>,
    sharedTransitionScope: SharedTransitionScope,
    animatedContentScope: AnimatedContentScope,
) {
    val context = LocalContext.current
    val eventHandler = LocalEventHandler.current
    val scope = rememberCoroutineScope()
    val hazeState = LocalHazeState.current

    val safUri by remember { PrivateFolderManager.getUri(context) }.collectAsStateWithLifecycle(initialValue = "")
    val extraPaths by remember { PrivateFolderManager.getExtraPaths(context) }.collectAsStateWithLifecycle(initialValue = emptySet())

    var openSafFolder by remember { mutableStateOf(false) }
    var openLocalPath by remember { mutableStateOf<String?>(null) }
    var pendingRemovePath by remember { mutableStateOf<String?>(null) }

    // Memory-only auth gate shared across the private folder hub.
    var isAuthenticated by remember { mutableStateOf(false) }
    var authType by remember { mutableStateOf<VaultAuthType?>(null) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var reauthOnStart by remember { mutableStateOf(false) }
    var deviceAuthPending by remember { mutableStateOf(false) }

    val deviceOutcome = remember { mutableStateOf<Boolean?>(null) }
    val biometricState = rememberBiometricState(
        title = stringResource(Res.string.private_folder_unlock),
        subtitle = stringResource(Res.string.private_folder_unlock_subtitle),
        onSuccess = { deviceOutcome.value = true },
        onFailed = { deviceOutcome.value = false }
    )
    val deviceAuth = remember(biometricState) {
        VaultDeviceAuthBridge(
            isSupported = biometricState.isSupported,
            authenticateAction = { biometricState.authenticate() },
            cancelAction = { biometricState.cancelAuthentication() },
            outcomeState = deviceOutcome
        )
    }

    suspend fun evaluateGate() {
        val mode = VaultPasswordManager.getPrivateFolderMode(context)
        val credential = if (mode == GateMode.CUSTOM) {
            VaultPasswordManager.getCredentialStatus(context, VaultPasswordManager.PRIVATE_FOLDER_UUID)
        } else null
        when (val action = VaultGatePolicy.resolve(mode, deviceAuth.isSupported, credential)) {
            is VaultGateAction.Reveal -> {
                showPasswordDialog = false
                isAuthenticated = true
            }
            is VaultGateAction.ChallengeDevice -> {
                showPasswordDialog = false
                deviceAuthPending = true
                deviceAuth.authenticate()
            }
            is VaultGateAction.ChallengeCustom -> {
                authType = action.authType
                showPasswordDialog = true
            }
            is VaultGateAction.Deny -> eventHandler.navigateUp()
        }
    }

    LaunchedEffect(Unit) { evaluateGate() }
    LaunchedEffect(deviceOutcome.value) {
        when (deviceOutcome.value) {
            true -> {
                deviceAuth.consumeOutcome()
                if (deviceAuthPending) isAuthenticated = true
                deviceAuthPending = false
            }
            false -> {
                deviceAuth.consumeOutcome()
                val wasPending = deviceAuthPending
                deviceAuthPending = false
                if (wasPending) eventHandler.navigateUp()
            }
            null -> Unit
        }
    }

    val processLifecycle = ProcessLifecycleOwner.get()
    DisposableEffect(processLifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !deviceAuthPending) {
                isAuthenticated = false
                reauthOnStart = true
            } else if (event == Lifecycle.Event.ON_START && reauthOnStart) {
                reauthOnStart = false
                scope.launch { evaluateGate() }
            }
        }
        processLifecycle.lifecycle.addObserver(observer)
        onDispose { processLifecycle.lifecycle.removeObserver(observer) }
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                scope.launch {
                    PrivateFolderManager.onFolderPicked(context, uri)
                    Toast.makeText(context, "已添加私密文件夹", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    if (showPasswordDialog && !isAuthenticated) {
        VaultPasswordUnlockDialog(
            authType = authType,
            onDismiss = {
                showPasswordDialog = false
                eventHandler.navigateUp()
            },
            onSubmit = { secret ->
                scope.launch {
                    when (val res = VaultPasswordManager.verifyPassword(
                        context,
                        VaultPasswordManager.PRIVATE_FOLDER_UUID,
                        secret,
                    )) {
                        is VerifyResult.Success -> {
                            showPasswordDialog = false
                            passwordError = null
                            isAuthenticated = true
                        }
                        is VerifyResult.Failed -> passwordError = "密码错误，剩余 ${res.attemptsLeft} 次"
                        is VerifyResult.LockedOut -> passwordError = "尝试过多，请 ${res.cooldownMs / 1000} 秒后重试"
                    }
                }
            },
            errorMessage = passwordError,
        )
        return
    }
    if (!isAuthenticated) return

    // Viewing the SAF-backed folder (reuses existing PrivateFolderContent with flat compact grid).
    if (openSafFolder) {
        PrivateFolderContent(
            paddingValues = paddingValues,
            isScrolling = isScrolling,
            metadataState = metadataState,
            gridSizeIndex = rememberGridSize(),
            privateFolderAlbumId = PrivateFolderViewModel.PRIVATE_FOLDER_ALBUM_ID,
            lifecycleOwner = processLifecycle,
            deviceAuth = deviceAuth,
            resolveGateAction = { VaultGateAction.Reveal },
            verifyPassword = { VerifyResult.Success },
            onNavigateUp = { openSafFolder = false },
            onOpenSecuritySettings = { eventHandler.navigate(Screen.PrivateFolderSecurityScreen()) },
            onMediaClick = { media ->
                eventHandler.navigate(
                    Screen.MediaViewScreen.idAndAlbum(
                        media.id,
                        PrivateFolderViewModel.PRIVATE_FOLDER_ALBUM_ID
                    )
                )
            },
            mediaStateProvider = {
                injectViewModel<PrivateFolderViewModel> { privateFolderViewModel }.mediaState.collectAsStateWithLifecycle()
            },
            selectionSheet = { mediaState, selectedMediaList ->
                SelectionSheet(
                    modifier = Modifier.align(Alignment.BottomEnd),
                    allMedia = mediaState,
                    selectedMedia = selectedMediaList,
                    isInPrivateFolder = true
                )
            },
            sharedTransitionScope = sharedTransitionScope,
            animatedContentScope = animatedContentScope
        )
        return
    }

    // Viewing one local directory private folder in a compact flat 3-column grid.
    val activeLocalPath = openLocalPath
    if (activeLocalPath != null) {
        LocalPrivateFolderGrid(
            folderPath = activeLocalPath,
            onBack = { openLocalPath = null },
        )
        return
    }

    // Multi-folder hub list.
    val sortedLocal = remember(extraPaths) { extraPaths.sortedBy { File(it).name.lowercase(Locale.ROOT) } }
    Scaffold(
        topBar = {
            GalleryPageTopBar(
                title = "私密文件夹",
                count = (sortedLocal.size + if (safUri.isNotEmpty()) 1 else 0).takeIf { it > 0 }?.toString(),
                onBack = eventHandler::navigateUp,
                hazeState = hazeState,
                actions = {
                    GalleryPageTopBarAction(
                        icon = Icons.Outlined.Add,
                        contentDescription = "添加私密文件夹",
                        onClick = { folderPicker.launch(PrivateFolderManager.createPickerIntent()) },
                    )
                    GalleryPageTopBarAction(
                        icon = Icons.Outlined.Lock,
                        contentDescription = "安全验证设置",
                        onClick = { eventHandler.navigate(Screen.PrivateFolderSecurityScreen()) },
                    )
                },
            )
        }
    ) { padding ->
        if (safUri.isEmpty() && sortedLocal.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = "还没有私密文件夹。\n点击右上角「+」选择目录，或在相册页长按任意相册选择「设为私密文件夹」。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (safUri.isNotEmpty()) {
                    item(key = "saf_folder") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth().clickable { openSafFolder = true },
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(Icons.Outlined.FolderSpecial, null, tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f)) {
                                    Text("默认私密文件夹 (SAF)", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = safUri.substringAfterLast("%3A").replace("%2F", "/").ifBlank { "已配置目录" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                items(sortedLocal, key = { it }) { path ->
                    val dir = File(path)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth().clickable { openLocalPath = path },
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Outlined.FolderSpecial, null, tint = MaterialTheme.colorScheme.secondary)
                            Column(Modifier.weight(1f)) {
                                Text(dir.name.ifBlank { path }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = path,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { pendingRemovePath = path }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "移除")
                            }
                        }
                    }
                }
            }
        }
    }

    pendingRemovePath?.let { path ->
        AlertDialog(
            onDismissRequest = { pendingRemovePath = null },
            title = { Text("移除私密文件夹？") },
            text = { Text("请选择移除「${File(path).name}」后的处理方式：") },
            confirmButton = {
                TextButton(onClick = {
                    pendingRemovePath = null
                    scope.launch {
                        PrivateFolderManager.removeLocalFolder(context, path, reveal = true)
                        Toast.makeText(context, "已恢复相册可见并移除", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("删除 .nomedia 并恢复可见") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingRemovePath = null
                    scope.launch {
                        PrivateFolderManager.removeLocalFolder(context, path, reveal = false)
                        Toast.makeText(context, "已从列表移除（保持隐藏）", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("仅移除（保持隐藏）") }
            },
        )
    }
}

@Composable
private fun LocalPrivateFolderGrid(
    folderPath: String,
    onBack: () -> Unit,
) {
    val dir = remember(folderPath) { File(folderPath) }
    var files by remember { mutableStateOf<List<File>>(emptyList()) }
    var previewFile by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(folderPath) {
        files = withContext(Dispatchers.IO) {
            dir.listFiles()?.filter { f ->
                f.isFile && f.extension.lowercase(Locale.ROOT) in MEDIA_EXTENSIONS
            }?.sortedByDescending { it.lastModified() }.orEmpty()
        }
    }

    Scaffold(
        topBar = {
            GalleryPageTopBar(
                title = dir.name.ifBlank { "私密文件夹" },
                count = files.size.takeIf { it > 0 }?.toString(),
                onBack = onBack,
            )
        }
    ) { padding ->
        if (files.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("文件夹内暂无媒体文件", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(files, key = { it.absolutePath }) { file ->
                    val isVideo = file.extension.lowercase(Locale.ROOT) in VIDEO_EXTENSIONS
                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clickable { previewFile = file },
                    ) {
                        LocalMediaImageRenderer.current.RenderImage(
                            modifier = Modifier.fillMaxSize(),
                            model = file.toUri(),
                            contentScale = ContentScale.Crop,
                            contentDescription = file.name,
                            signature = "${file.absolutePath}_${file.lastModified()}",
                        )
                        if (isVideo) {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(4.dp)
                                    .size(18.dp)
                                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f), CircleShape)
                                    .padding(2.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    previewFile?.let { file ->
        Dialog(
            onDismissRequest = { previewFile = null },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim)
                    .clickable { previewFile = null },
            ) {
                LocalMediaImageRenderer.current.RenderImage(
                    modifier = Modifier.fillMaxSize(),
                    model = file.toUri(),
                    contentScale = ContentScale.Fit,
                    contentDescription = file.name,
                    signature = "${file.absolutePath}_${file.lastModified()}",
                )
                IconButton(
                    onClick = { previewFile = null },
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 36.dp, end = 12.dp),
                ) {
                    Icon(Icons.Outlined.Close, contentDescription = "关闭", tint = MaterialTheme.colorScheme.inverseOnSurface)
                }
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp),
                )
            }
        }
    }
}
