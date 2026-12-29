/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.app.presentation.mediaview.components

import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import org.jetbrains.compose.resources.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dot.gallery.cloud.core.CloudRuntimeSettings
import com.dot.gallery.cloud.ui.CloudSelectionViewModel
import com.dot.gallery.core.LocalMediaDistributor
import com.dot.gallery.core.LocalMediaHandler
import com.dot.gallery.core.PendingRemovalScope
import com.dot.gallery.core.Settings
import com.dot.gallery.core.ui.mediaview.ViewerActionPlacement
import com.dot.gallery.core.ui.mediaview.VisualSearchTarget
import com.dot.gallery.core.util.SdkCompat
import com.dot.gallery.domain.model.Media
import com.dot.gallery.domain.model.MediaState
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.domain.model.Vault
import com.dot.gallery.domain.util.getUri
import com.dot.gallery.feature.viewer.MediaViewQuickBottomBar as FeatureMediaViewQuickBottomBar
import com.dot.gallery.domain.trash.TrashDialogAction
import com.dot.gallery.data.data_source.KeychainHolder
import com.dot.gallery.data.repository.MediaMutationResult
import com.dot.gallery.feature.vault.privatefolder.PrivateFolderMoveViewModel
import com.dot.gallery.feature.vault.privatefolder.PrivateFolderViewModel
import com.dot.gallery.core.ui.util.rememberActivityResult
import com.dot.gallery.app.presentation.encrypted.EncryptOptionsDialog
import com.dot.gallery.app.presentation.util.toastError
import com.dot.gallery.core.crypto.FastFileShredder
import com.dot.gallery.core.crypto.MyFileEncryptCodec
import java.io.File
import com.dot.gallery.app.presentation.vault.rememberVaultSelectorGate
import com.dot.gallery.core.ui.settings.rememberPreference
import com.dot.gallery.domain.settings.SettingsKeys
import com.dot.gallery.feature.vault.VaultViewModel
import com.dot.gallery.feature.vault.ui.components.AddToVaultSheet
import com.dot.gallery.feature.vault.ui.components.SelectVaultSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.dot.gallery.domain.uri.path
import com.dot.gallery.domain.util.isCloud
import com.dot.gallery.domain.util.isEncrypted
import com.dot.gallery.domain.util.isFavorite
import com.dot.gallery.domain.util.isImage
import com.dot.gallery.domain.util.isVideo
import com.dot.gallery.app.presentation.util.launchEditIntent
import com.dot.gallery.feature.viewer.MediaViewButton
import com.dot.gallery.core.presentation.util.copyEncryptedMediaToClipboard
import com.dot.gallery.core.ui.util.launchWriteRequest
import com.dot.gallery.core.ui.util.writeRequest
import com.dot.gallery.core.ui.util.rememberAppBottomSheetState
import com.dot.gallery.core.presentation.util.shareMedia
import com.dot.gallery.app.presentation.util.launchEditImageIntent
import com.dot.gallery.core.presentation.util.copyMediaToClipboard
import com.dot.gallery.core.presentation.util.shareEncryptedMedia
import com.dot.gallery.app.presentation.util.launchOpenWithIntent
import com.dot.gallery.core.presentation.components.TrashDialog
import com.dot.gallery.app.presentation.util.launchUseAsIntent
import com.dot.gallery.injection.injectViewModel
import com.dot.gallery.feature.viewer.isReadOnlyCloudMedia
import com.dot.gallery.generated.resources.Res
import com.dot.gallery.generated.resources.action_delete_permanently
import com.dot.gallery.generated.resources.cloud_media_delete_failed
import com.dot.gallery.generated.resources.download_complete
import com.dot.gallery.generated.resources.download_failed
import com.dot.gallery.generated.resources.downloading
import com.dot.gallery.generated.resources.error_toast
import com.dot.gallery.generated.resources.media_ignored_toast
import com.dot.gallery.generated.resources.trash_restore
import com.dot.gallery.generated.resources.vault_hide_in_progress
import com.dot.gallery.generated.resources.vault_hide_no_local_items

/**
 * App-side host for the viewer quick-action pill: keeps the legacy call signature and
 * wires every platform/app seam (share/copy/edit/rename intents, trash + restore
 * dialogs, vault flows, private-folder SAF delete, optimistic favorite toggling)
 * into the shared `feature.viewer` implementation.
 */
@Composable
fun <T : Media> MediaViewQuickBottomBar(
    currentMedia: T?,
    showDeleteButton: Boolean,
    enabled: Boolean,
    deleteMedia: ((Vault, T, () -> Unit) -> Unit)?,
    restoreMedia: ((Vault, T, () -> Unit) -> Unit)?,
    currentVault: Vault?,
    isImageDark: Boolean = false,
    autoContrast: Boolean = false,
    // Visual-search slot: non-null target when the feature is enabled, resolved, and placed here.
    visualSearchTarget: VisualSearchTarget? = null,
    visualSearchTitle: String = "",
    onVisualSearch: (T) -> Unit = {},
    onTrashConfirmed: () -> Unit = {},
    // Top-bar slot instances borrow the app bar's follow-theme and may render CAST.
    placement: ViewerActionPlacement = ViewerActionPlacement.BOTTOM,
    castButton: (@Composable (followTheme: Boolean) -> Unit)? = null,
    onRotate: (() -> Unit)? = null,
    followThemeOverride: Boolean? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val handler = LocalMediaHandler.current
    val distributor = LocalMediaDistributor.current
    val cloudSelectionViewModel = injectViewModel<CloudSelectionViewModel> {cloudSelectionViewModel}
    val cloudSettingsByConfigId by CloudRuntimeSettings.settingsByConfigId.collectAsStateWithLifecycle()
    val isPrivateFolderItem =
        currentMedia?.albumID == PrivateFolderViewModel.PRIVATE_FOLDER_ALBUM_ID
    val providerSupportsTrash = currentMedia?.isCloud == true &&
        cloudSelectionViewModel.supportsTrash(listOf(currentMedia))
    val providerSupportsFavorite = currentMedia?.isCloud == true &&
        cloudSelectionViewModel.supportsFavorite(listOf(currentMedia))

    // Lazily create a single KeychainHolder for encrypted operations
    val keychainHolder = remember(currentVault) {
        if (currentVault != null) lazy { KeychainHolder(context) } else null
    }
    val defaultEditor by Settings.Misc.rememberDefaultImageEditor()

    val downloadingText = stringResource(Res.string.downloading)
    val downloadCompleteText = stringResource(Res.string.download_complete)
    val downloadFailedText = stringResource(Res.string.download_failed)
    val deletionError = toastError(
        stringResource(
            if (currentMedia?.isCloud == true) {
                Res.string.cloud_media_delete_failed
            } else {
                Res.string.error_toast
            }
        )
    )
    val renameErrorToast = toastError()
    val mediaIgnoredToast = stringResource(Res.string.media_ignored_toast)
    val hideInProgressText = stringResource(Res.string.vault_hide_in_progress)
    val noLocalItemsText = stringResource(Res.string.vault_hide_no_local_items)
    var ignoredMediaIds by rememberPreference(SettingsKeys.ignoredMediaIds)
    val vaultViewModel = injectViewModel<VaultViewModel> { vaultViewModel }
    val vaults by vaultViewModel.vaultState.collectAsStateWithLifecycle()
    var vaultEncryptBehavior by Settings.Vault.rememberVaultEncryptBehavior()
    val vaultSheetState = rememberAppBottomSheetState()
    val addToVaultSheetState = rememberAppBottomSheetState()
    var pendingHideMedia by remember { mutableStateOf<T?>(null) }
    var pendingEncryptMedia by remember { mutableStateOf<T?>(null) }
    var showAllFilesPrompt by remember { mutableStateOf(false) }
    var hideTargetVault by remember { mutableStateOf<Vault?>(null) }
    val vaultSelectorGate = rememberVaultSelectorGate()
    val hideResult = rememberActivityResult(onResultOk = {
        pendingHideMedia?.let {
            distributor.markPendingRemoval(setOf(it.id), PendingRemovalScope.NON_TRASH)
            onTrashConfirmed()
        }
        pendingHideMedia = null
    })
    if (placement == ViewerActionPlacement.BOTTOM) {
        LaunchedEffect(vaultViewModel) {
            vaultViewModel.userMessage.collect { message ->
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
        LaunchedEffect(vaultViewModel) {
            vaultViewModel.pendingDeletions.collect { leftovers ->
                if (leftovers.isNotEmpty()) {
                    if (SdkCompat.supportsMediaStoreRequests) {
                        val intentSender = MediaStore.createDeleteRequest(
                            context.contentResolver,
                            leftovers
                        ).intentSender
                        val senderRequest = IntentSenderRequest.Builder(intentSender)
                            .setFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION, 0)
                            .build()
                        hideResult.launch(senderRequest)
                    } else {
                        withContext(Dispatchers.IO) {
                            leftovers.forEach { uri ->
                                runCatching { context.contentResolver.delete(uri, null, null) }
                            }
                        }
                        pendingHideMedia?.let {
                            distributor.markPendingRemoval(setOf(it.id), PendingRemovalScope.NON_TRASH)
                            onTrashConfirmed()
                        }
                        pendingHideMedia = null
                    }
                }
            }
        }
        SelectVaultSheet(
            state = vaultSheetState,
            vaultState = vaults,
            requireGateAuth = true,
            resolveGateAction = vaultSelectorGate.resolveGateAction,
            verifyGateSecret = vaultSelectorGate.verifyGateSecret,
            deviceAuth = vaultSelectorGate.deviceAuth,
            onVaultSelected = { targetVault ->
                val media = pendingHideMedia ?: return@SelectVaultSheet
                val urisToHide = if (!media.isCloud && !media.isEncrypted) listOf(media.getUri()) else emptyList()
                if (urisToHide.isEmpty()) {
                    Toast.makeText(context, noLocalItemsText, Toast.LENGTH_SHORT).show()
                    pendingHideMedia = null
                    return@SelectVaultSheet
                }
                scope.launch {
                    when (vaultEncryptBehavior) {
                        Settings.Vault.ENCRYPT_DELETE -> {
                            Toast.makeText(context, hideInProgressText, Toast.LENGTH_SHORT).show()
                            vaultViewModel.encryptAndRequestDeletion(targetVault, urisToHide)
                        }
                        Settings.Vault.ENCRYPT_KEEP -> {
                            Toast.makeText(context, hideInProgressText, Toast.LENGTH_SHORT).show()
                            vaultViewModel.addMediaKeepOriginals(targetVault, urisToHide)
                            pendingHideMedia = null
                        }
                        else -> {
                            hideTargetVault = targetVault
                            addToVaultSheetState.show()
                        }
                    }
                }
            }
        )
        AddToVaultSheet(
            state = addToVaultSheetState,
            onEncryptAndDelete = {
                val vault = hideTargetVault ?: return@AddToVaultSheet
                val media = pendingHideMedia ?: return@AddToVaultSheet
                Toast.makeText(context, hideInProgressText, Toast.LENGTH_SHORT).show()
                scope.launch {
                    vaultViewModel.encryptAndRequestDeletion(vault, listOf(media.getUri()))
                }
            },
            onEncryptAndKeep = {
                val vault = hideTargetVault ?: return@AddToVaultSheet
                val media = pendingHideMedia ?: return@AddToVaultSheet
                Toast.makeText(context, hideInProgressText, Toast.LENGTH_SHORT).show()
                scope.launch {
                    vaultViewModel.addMediaKeepOriginals(vault, listOf(media.getUri()))
                    pendingHideMedia = null
                }
            },
            onBehaviorChanged = { vaultEncryptBehavior = it }
        )
        pendingEncryptMedia?.let { media ->
            EncryptOptionsDialog(
                title = "加密文件（.sa / .ssa）",
                targetDescription = "将加密 ${media.label} 至同目录 encrypted/ 文件夹（与 myFileEncrypt 互通）",
                onDismiss = { pendingEncryptMedia = null },
                onConfirm = { options ->
                    pendingEncryptMedia = null
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                        showAllFilesPrompt = true
                        return@EncryptOptionsDialog
                    }
                    if (media.path.isBlank()) {
                        Toast.makeText(context, "无法获取原文件路径，请确认本地存储访问权限", Toast.LENGTH_LONG).show()
                        return@EncryptOptionsDialog
                    }
                    Toast.makeText(context, "正在加密 ${media.label}…", Toast.LENGTH_SHORT).show()
                    scope.launch {
                        val src = File(media.path)
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                val stream = context.contentResolver.openInputStream(media.getUri())
                                    ?: throw IllegalStateException("无法打开原文件流")
                                val outFile = MyFileEncryptCodec.encryptStreamToSubfolder(
                                    input = stream,
                                    targetDirSource = src,
                                    fileName = src.name.ifBlank { media.label },
                                    password = options.password.toCharArray(),
                                    secretLevel = options.secretLevel,
                                )
                                if (options.shredOriginals) {
                                    FastFileShredder.shredFile(src, context)
                                }
                                outFile
                            }
                        }
                        result.onSuccess { outFile ->
                            val suffix = if (options.shredOriginals) "，原文件已粉碎删除" else ""
                            Toast.makeText(
                                context,
                                "已加密至 ${outFile.parentFile?.name}/${outFile.name}$suffix",
                                Toast.LENGTH_LONG,
                            ).show()
                            if (options.shredOriginals) {
                                distributor.markPendingRemoval(setOf(media.id), PendingRemovalScope.NON_TRASH)
                                onTrashConfirmed()
                            }
                        }.onFailure { err ->
                            Toast.makeText(
                                context,
                                "加密失败：${err.javaClass.simpleName}: ${err.message}",
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                },
            )
        }
        if (showAllFilesPrompt) {
            AlertDialog(
                onDismissRequest = { showAllFilesPrompt = false },
                title = { Text("需要「所有文件访问权限」") },
                text = { Text("Android 11+ 在相册同级创建 encrypted/ 目录并写入 .sa / .ssa 文件需要开启「所有文件访问权限」。") },
                confirmButton = {
                    TextButton(onClick = {
                        showAllFilesPrompt = false
                        val intent = Intent(AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        runCatching { context.startActivity(intent) }
                            .onFailure {
                                runCatching { context.startActivity(Intent(AndroidSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                                    .onFailure { Toast.makeText(context, "无法打开权限设置页，请在系统设置中搜索「所有文件访问权限」", Toast.LENGTH_LONG).show() }
                            }
                    }) { Text("前往开启") }
                },
                dismissButton = {
                    TextButton(onClick = { showAllFilesPrompt = false }) { Text("取消") }
                },
            )
        }
    }

    // The heart flips immediately via the distributor's optimistic override; the
    // underlying source catches up asynchronously.
    val favoriteOverrides by distributor.favoriteOverrides.collectAsStateWithLifecycle()
    val isFavorite = currentMedia?.let { favoriteOverrides[it.id] ?: it.isFavorite } == true
    val favoriteRequest = rememberActivityResult(onResultCanceled = {
        currentMedia?.let { distributor.clearFavoriteOverride(it.id) }
    })

    // Rename passes through a MediaStore write request first; the label travels in
    // pendingRename because the permission result callback carries no arguments.
    var pendingRename by remember { mutableStateOf<Pair<T, String>?>(null) }
    fun performRename() {
        val (target, newLabel) = pendingRename ?: return
        pendingRename = null
        scope.launch(Dispatchers.IO) {
            val done = newLabel != target.label &&
                newLabel.isNotBlank() &&
                handler.renameMedia(target, newLabel)
            if (done) {
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(target.path),
                    arrayOf(target.mimeType),
                    null
                )
            } else {
                renameErrorToast.show()
            }
        }
    }
    val renameRequest = rememberActivityResult(onResultOk = { performRename() })

    FeatureMediaViewQuickBottomBar(
        currentMedia = currentMedia,
        enabled = enabled,
        cloudReadOnly = currentMedia?.isReadOnlyCloudMedia(cloudSettingsByConfigId) == true,
        providerSupportsFavorite = providerSupportsFavorite,
        providerSupportsTrash = providerSupportsTrash,
        platformSupportsFavorite = SdkCompat.supportsFavorites,
        showDeleteButton = showDeleteButton,
        isPrivateFolderItem = isPrivateFolderItem,
        restoreMedia = restoreMedia,
        deleteMedia = deleteMedia,
        currentVault = currentVault,
        isImageDark = isImageDark,
        autoContrast = autoContrast,
        visualSearchTarget = visualSearchTarget,
        visualSearchTitle = visualSearchTitle,
        onVisualSearch = onVisualSearch,
        placement = placement,
        castButton = castButton,
        onRotate = onRotate,
        onAddToVault = if (placement == ViewerActionPlacement.BOTTOM) { media ->
            pendingHideMedia = media
            scope.launch { vaultSheetState.show() }
        } else null,
        onEncryptExternal = if (placement == ViewerActionPlacement.BOTTOM) { media ->
            pendingEncryptMedia = media
        } else null,
        onIgnore = { media ->
            ignoredMediaIds = ignoredMediaIds + media.id.toString()
            distributor.markPendingRemoval(setOf(media.id), PendingRemovalScope.NON_TRASH)
            Toast.makeText(context, mediaIgnoredToast, Toast.LENGTH_SHORT).show()
            onTrashConfirmed()
        },
        followThemeOverride = followThemeOverride,
        isFavorite = isFavorite,
        onToggleFavorite = { media, target ->
            scope.launch {
                distributor.setFavoriteOverride(media.id, target)
                handler.toggleFavorite(
                    result = favoriteRequest,
                    mediaList = arrayListOf(media),
                    favorite = target
                )
            }
        },
        onShare = { media ->
            scope.launch {
                if (media.isEncrypted && currentVault != null && keychainHolder != null) {
                    context.shareEncryptedMedia(media, currentVault, keychainHolder.value)
                } else {
                    context.shareMedia(media)
                }
            }
        },
        onCopyToClipboard = { media ->
            scope.launch {
                if (media.isEncrypted && currentVault != null && keychainHolder != null) {
                    context.copyEncryptedMediaToClipboard(media, keychainHolder.value)
                } else {
                    context.copyMediaToClipboard(media)
                }
            }
        },
        onDownload = { media ->
            scope.launch {
                Toast.makeText(context, downloadingText, Toast.LENGTH_SHORT).show()
                val result = handler.downloadCloudMedia(listOf(media))
                val count = result.getOrDefault(0)
                if (count > 0) {
                    Toast.makeText(context, downloadCompleteText, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, downloadFailedText, Toast.LENGTH_SHORT).show()
                }
            }
        },
        onEdit = { media ->
            if (media.isImage && defaultEditor != Settings.Misc.EDITOR_BUILTIN &&
                defaultEditor != Settings.Misc.EDITOR_STUDIO
            ) {
                try {
                    context.launchEditImageIntent(defaultEditor, media.getUri())
                } catch (_: Exception) {
                    scope.launch { context.launchEditIntent(media) }
                }
            } else {
                scope.launch { context.launchEditIntent(media) }
            }
        },
        onRename = { media, newLabel ->
            pendingRename = media to newLabel
            renameRequest.launchWriteRequest(media.writeRequest(context.contentResolver)) {
                performRename()
            }
        },
        onOpenAs = { media ->
            scope.launch {
                if (media.isVideo) context.launchOpenWithIntent(media)
                else context.launchUseAsIntent(media)
            }
        },
        trashSupported = SdkCompat.supportsTrash,
        cloudSupportsTrash = providerSupportsTrash,
        trashDialog = { state, action ->
            currentMedia?.let { media ->
                // A trashed item is arriving in the trash view (so the mark must not
                // hide it there); every other confirmation removes it from all views.
                val pendingScope = if (action == TrashDialogAction.TRASH) {
                    PendingRemovalScope.NON_TRASH
                } else {
                    PendingRemovalScope.EVERYWHERE
                }
                // Cloud copies backing up the viewed item, for the device/cloud/both picker.
                val timelineState by distributor.timelineMediaFlow.collectAsStateWithLifecycle(
                    initialValue = MediaState<UriMedia>()
                )
                // Ids resolved by the delete-scope picker (can include cloud backup copies),
                // stashed while a MediaStore request is in flight.
                var pendingRemovalIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
                val markPendingRemoval = {
                    val ids = pendingRemovalIds.ifEmpty { setOf(media.id) }
                    distributor.markPendingRemoval(ids, pendingScope)
                    pendingRemovalIds = emptySet()
                    if (media.id in ids) onTrashConfirmed()
                }
                val result = rememberActivityResult(
                    onResultCanceled = {
                        pendingRemovalIds = emptySet()
                        scope.launch { state.hide() }
                    },
                    onResultOk = markPendingRemoval
                )
                TrashDialog(
                    appBottomSheetState = state,
                    data = listOf(media),
                    action = if (deleteMedia != null && currentVault != null) {
                        TrashDialogAction.DELETE
                    } else {
                        action
                    },
                    cloudBackups = timelineState.cloudBackups,
        supportsCloudTrash = { cloudSelectionViewModel.supportsTrash(it) },
    ) { items ->
                    if (deleteMedia != null && currentVault != null) {
                        if (items.isNotEmpty()) {
                            deleteMedia(currentVault, media) {}
                        }
                        distributor.markPendingRemoval(
                            items.map { m -> m.id }.toSet(),
                            PendingRemovalScope.EVERYWHERE
                        )
                        onTrashConfirmed()
                    } else {
                        val mutationResult = if (action == TrashDialogAction.TRASH) {
                            handler.trashMedia(result, items, true)
                        } else {
                            handler.deleteMedia(result, items)
                        }
                        when (mutationResult) {
                            MediaMutationResult.COMPLETED -> {
                                val removedIds = items.mapTo(HashSet()) { m -> m.id }
                                distributor.markPendingRemoval(removedIds, pendingScope)
                                // Only leave the viewer when the viewed item itself was
                                // removed — a cloud-only scope keeps the local copy.
                                if (media.id in removedIds) onTrashConfirmed()
                            }
                            MediaMutationResult.FAILED -> deletionError.show()
                            MediaMutationResult.REQUEST_LAUNCHED ->
                                pendingRemovalIds = items.mapTo(HashSet()) { m -> m.id }
                        }
                    }
                }
            }
        },
        privateFolderDeleteDialog = { state ->
            val privateFolderViewModel = injectViewModel<PrivateFolderMoveViewModel> {privateFolderMoveViewModel}
            TrashDialog(
                appBottomSheetState = state,
                data = listOfNotNull(currentMedia),
                action = TrashDialogAction.DELETE,
        supportsCloudTrash = { cloudSelectionViewModel.supportsTrash(it) },
    ) { items ->
                privateFolderViewModel.deleteFromPrivateFolder(items)
                onTrashConfirmed()
            }
        },
        trashedActions = { media, followTheme ->
            val restoreSheetState = rememberAppBottomSheetState()
            val deleteSheetState = rememberAppBottomSheetState()
            // Scope of the in-flight restore/delete request — restore only leaves the trash
            // view while a permanent delete leaves every view.
            var pendingRemovalScope by remember {
                mutableStateOf(PendingRemovalScope.EVERYWHERE)
            }
            val result = rememberActivityResult(onResultOk = {
                distributor.markPendingRemoval(setOf(media.id), pendingRemovalScope)
                onTrashConfirmed()
            })
            MediaViewButton(
                currentMedia = media,
                imageVector = Icons.Outlined.RestoreFromTrash,
                title = stringResource(Res.string.trash_restore),
                followTheme = followTheme,
                enabled = enabled
            ) {
                scope.launch { restoreSheetState.show() }
            }
            MediaViewButton(
                currentMedia = media,
                imageVector = Icons.Outlined.DeleteOutline,
                title = stringResource(Res.string.action_delete_permanently),
                enabled = enabled
            ) {
                scope.launch { deleteSheetState.show() }
            }
            TrashDialog(
                appBottomSheetState = restoreSheetState,
                data = listOf(media),
                action = TrashDialogAction.RESTORE,
        supportsCloudTrash = { cloudSelectionViewModel.supportsTrash(it) },
    ) {
                val mutationResult = handler.trashMedia(
                    result = result,
                    mediaList = it,
                    trash = false
                )
                when (mutationResult) {
                    MediaMutationResult.COMPLETED -> {
                        distributor.markPendingRemoval(
                            it.map { m -> m.id }.toSet(),
                            PendingRemovalScope.TRASH_ONLY
                        )
                        onTrashConfirmed()
                    }
                    MediaMutationResult.REQUEST_LAUNCHED ->
                        pendingRemovalScope = PendingRemovalScope.TRASH_ONLY
                    MediaMutationResult.FAILED -> Unit
                }
            }
            TrashDialog(
                appBottomSheetState = deleteSheetState,
                data = listOf(media),
                action = TrashDialogAction.DELETE,
        supportsCloudTrash = { cloudSelectionViewModel.supportsTrash(it) },
    ) {
                val mutationResult = handler.deleteMedia(result = result, mediaList = it)
                when (mutationResult) {
                    MediaMutationResult.COMPLETED -> {
                        distributor.markPendingRemoval(
                            it.map { m -> m.id }.toSet(),
                            PendingRemovalScope.EVERYWHERE
                        )
                        onTrashConfirmed()
                    }
                    MediaMutationResult.REQUEST_LAUNCHED ->
                        pendingRemovalScope = PendingRemovalScope.EVERYWHERE
                    MediaMutationResult.FAILED -> Unit
                }
            }
        },
    )
}
