package com.dot.gallery.app.presentation.encrypted

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dot.gallery.core.AppIdentity
import com.dot.gallery.core.LocalEventHandler
import com.dot.gallery.core.crypto.FastFileShredder
import com.dot.gallery.core.crypto.MyFileEncryptCodec
import com.dot.gallery.core.navigateUp
import com.dot.gallery.core.presentation.components.GalleryPageTopBar
import com.dot.gallery.core.presentation.components.GalleryPageTopBarAction
import com.dot.gallery.core.presentation.components.rememberScrolledUnderTopBar
import com.dot.gallery.core.presentation.util.LocalHazeState
import com.dot.gallery.domain.model.AlbumState
import com.dot.gallery.feature.vault.domain.model.GateMode
import com.dot.gallery.feature.vault.domain.model.VaultAuthType
import com.dot.gallery.feature.vault.domain.model.VaultGateAction
import com.dot.gallery.feature.vault.domain.model.VerifyResult
import com.dot.gallery.feature.vault.domain.util.VaultGatePolicy
import com.dot.gallery.feature.vault.ui.PrivateFolderSecuritySetupContent
import com.dot.gallery.feature.vault.ui.components.VaultPasswordUnlockDialog
import com.dot.gallery.feature.vault.utils.VaultPasswordManager
import com.dot.gallery.feature.vault.utils.rememberBiometricState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import javax.crypto.AEADBadTagException

data class EncryptOptions(
    val password: String,
    val secretLevel: Boolean,
    val shredOriginals: Boolean,
)

/** Shared dialog for single-photo and batch-folder GCM2/SEC2 encryption. */
@Composable
fun EncryptOptionsDialog(
    title: String,
    targetDescription: String,
    onDismiss: () -> Unit,
    onConfirm: (EncryptOptions) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var secretLevel by remember { mutableStateOf(false) }
    var shredOriginals by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = targetDescription,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("加密密码（请牢记，丢失无法解密）") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = null,
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { secretLevel = false },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = !secretLevel, onClick = { secretLevel = false })
                    Text("普通加密（GCM2 / .sa）", style = MaterialTheme.typography.bodyMedium)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { secretLevel = true },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = secretLevel, onClick = { secretLevel = true })
                    Text("重要密级（SEC2 / .ssa）", style = MaterialTheme.typography.bodyMedium)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { shredOriginals = !shredOriginals },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = shredOriginals, onCheckedChange = { shredOriginals = it })
                    Text("加密完成后极速粉碎删除原文件", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = password.isNotEmpty(),
                onClick = { onConfirm(EncryptOptions(password, secretLevel, shredOriginals)) },
            ) {
                Text("开始加密")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun DecryptPasswordDialog(
    title: String,
    subtitle: String,
    showDeleteEncrypted: Boolean,
    initialPassword: String,
    onDismiss: () -> Unit,
    onConfirm: (password: String, rememberInSession: Boolean, deleteEncrypted: Boolean) -> Unit,
) {
    var password by remember { mutableStateOf(initialPassword) }
    var showPassword by remember { mutableStateOf(false) }
    var rememberInSession by remember { mutableStateOf(initialPassword.isNotEmpty()) }
    var deleteEncrypted by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("解密密码") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = null,
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { rememberInSession = !rememberInSession },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = rememberInSession, onCheckedChange = { rememberInSession = it })
                    Text("本次页面内临时记住（仅内存，不落盘）", style = MaterialTheme.typography.bodySmall)
                }
                if (showDeleteEncrypted) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { deleteEncrypted = !deleteEncrypted },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = deleteEncrypted, onCheckedChange = { deleteEncrypted = it })
                        Text("解密完成后删除原密文文件", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = password.isNotEmpty(),
                onClick = { onConfirm(password, rememberInSession, deleteEncrypted) },
            ) { Text("确认") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

private data class EncryptedFileEntry(
    val file: File,
    val isSecret: Boolean,
    val sizeBytes: Long,
)

private data class FolderEncryptTarget(
    val dir: File,
    val label: String,
    val fileCount: Int,
)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ExternalEncryptScreen(
    albumsState: State<AlbumState>,
) {
    val context = LocalContext.current
    val eventHandler = LocalEventHandler.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val hazeState = LocalHazeState.current

    // Independent auth gate (reuses VaultPasswordManager with dedicated ENCRYPTED_FILES_UUID).
    var isAuthenticated by remember { mutableStateOf(false) }
    var gateResolved by remember { mutableStateOf(false) }
    var gateAuthType by remember { mutableStateOf<VaultAuthType?>(null) }
    var showUnlockDialog by remember { mutableStateOf(false) }
    var unlockError by remember { mutableStateOf<String?>(null) }
    var showSecurityDialog by remember { mutableStateOf(false) }
    var currentGateMode by remember { mutableStateOf(GateMode.NONE) }
    var reauthOnResume by remember { mutableStateOf(false) }

    val biometricState = rememberBiometricState(
        title = "解锁加密文件",
        subtitle = "验证身份以访问 .sa / .ssa 加密文件",
        onSuccess = {
            isAuthenticated = true
            gateResolved = true
        },
        onFailed = { eventHandler.navigateUp() },
    )

    suspend fun evaluateGate() {
        val mode = VaultPasswordManager.getEncryptedFilesMode(context)
        currentGateMode = mode
        val credential = if (mode == GateMode.CUSTOM) {
            VaultPasswordManager.getCredentialStatus(context, VaultPasswordManager.ENCRYPTED_FILES_UUID)
        } else null
        when (val action = VaultGatePolicy.resolve(mode, biometricState.isSupported, credential)) {
            is VaultGateAction.Reveal -> {
                showUnlockDialog = false
                isAuthenticated = true
            }
            is VaultGateAction.ChallengeDevice -> {
                showUnlockDialog = false
                biometricState.authenticate()
            }
            is VaultGateAction.ChallengeCustom -> {
                gateAuthType = action.authType
                showUnlockDialog = true
            }
            is VaultGateAction.Deny -> {
                eventHandler.navigateUp()
            }
        }
        gateResolved = true
    }

    LaunchedEffect(Unit) { evaluateGate() }

    val processLifecycle = ProcessLifecycleOwner.get()
    DisposableEffect(processLifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && currentGateMode != GateMode.NONE) {
                isAuthenticated = false
                reauthOnResume = true
            } else if (event == Lifecycle.Event.ON_START && reauthOnResume) {
                reauthOnResume = false
                scope.launch { evaluateGate() }
            }
        }
        processLifecycle.lifecycle.addObserver(observer)
        onDispose { processLifecycle.lifecycle.removeObserver(observer) }
    }

    if (showUnlockDialog && !isAuthenticated) {
        VaultPasswordUnlockDialog(
            authType = gateAuthType,
            title = "解锁加密文件",
            subtitle = "请输入加密文件专属验证密码",
            onDismiss = {
                showUnlockDialog = false
                eventHandler.navigateUp()
            },
            onSubmit = { secret ->
                scope.launch {
                    when (val res = VaultPasswordManager.verifyPassword(
                        context,
                        VaultPasswordManager.ENCRYPTED_FILES_UUID,
                        secret,
                    )) {
                        is VerifyResult.Success -> {
                            showUnlockDialog = false
                            unlockError = null
                            isAuthenticated = true
                        }
                        is VerifyResult.Failed -> unlockError = "密码错误，剩余 ${res.attemptsLeft} 次尝试"
                        is VerifyResult.LockedOut -> unlockError = "尝试过多，请 ${res.cooldownMs / 1000} 秒后重试"
                    }
                }
            },
            errorMessage = unlockError,
        )
        return
    }
    if (!isAuthenticated) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
            if (!gateResolved) CircularProgressIndicator()
        }
        return
    }

    val storageRoot = remember { Environment.getExternalStorageDirectory() }
    var currentBrowseRelPath by remember { mutableStateOf("") }
    BackHandler(enabled = selectedTab == 0 && currentBrowseRelPath.isNotEmpty()) {
        currentBrowseRelPath = currentBrowseRelPath.substringBeforeLast('/', "")
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var isScanning by remember { mutableStateOf(false) }
    var encryptedFiles by remember { mutableStateOf<List<EncryptedFileEntry>>(emptyList()) }
    var sessionPassword by remember { mutableStateOf("") }
    var hasAllFilesAccess by remember {
        mutableStateOf(Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager())
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasAllFilesAccess = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var progressText by remember { mutableStateOf<String?>(null) }
    var progressDone by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }

    var pendingFolderEncrypt by remember { mutableStateOf<FolderEncryptTarget?>(null) }
    var pendingDecryptFile by remember { mutableStateOf<EncryptedFileEntry?>(null) }
    var pendingBatchDecrypt by remember { mutableStateOf(false) }
    var pendingPreviewFile by remember { mutableStateOf<EncryptedFileEntry?>(null) }
    var previewBitmap by remember { mutableStateOf<Pair<String, Bitmap>?>(null) }
    val previewTempFiles = remember { mutableListOf<File>() }

    // Shred any temp video preview files and wipe in-memory session password on exit.
    DisposableEffect(Unit) {
        onDispose {
            sessionPassword = ""
            previewTempFiles.forEach { FastFileShredder.shredFile(it) }
            previewTempFiles.clear()
        }
    }

    fun scanEncryptedFiles() {
        scope.launch {
            isScanning = true
            val found = withContext(Dispatchers.IO) {
                val roots = linkedSetOf<File>()
                Environment.getExternalStorageDirectory()?.takeIf { it.exists() }?.let(roots::add)
                val out = mutableListOf<EncryptedFileEntry>()
                val skipNames = setOf("Android", ".thumbnails", ".cache")
                fun walk(dir: File, depth: Int) {
                    if (depth > 8 || !dir.isDirectory || !dir.canRead()) return
                    val children = dir.listFiles() ?: return
                    for (child in children) {
                        if (child.isDirectory) {
                            if (child.name !in skipNames) walk(child, depth + 1)
                        } else if (MyFileEncryptCodec.isEncryptedFileName(child.name)) {
                            out += EncryptedFileEntry(
                                file = child,
                                isSecret = MyFileEncryptCodec.isSecretLevelFile(child),
                                sizeBytes = child.length(),
                            )
                        }
                    }
                }
                roots.forEach { walk(it, 0) }
                out.sortedByDescending { it.file.lastModified() }
            }
            encryptedFiles = found
            isScanning = false
        }
    }

    LaunchedEffect(Unit) { scanEncryptedFiles() }

    val folderTargets = remember(albumsState.value.albums) {
        val seen = hashSetOf<String>()
        albumsState.value.albums
            .filter { !it.relativePath.startsWith("cloud/") && it.pathToThumbnail.isNotBlank() }
            .mapNotNull { album ->
                val dir = File(album.pathToThumbnail).parentFile ?: return@mapNotNull null
                if (!dir.exists() || !dir.isDirectory || !seen.add(dir.absolutePath)) return@mapNotNull null
                val plainCount = dir.listFiles()?.count {
                    it.isFile && !MyFileEncryptCodec.isEncryptedFileName(it.name) && !it.name.startsWith(".")
                } ?: 0
                if (plainCount == 0) return@mapNotNull null
                FolderEncryptTarget(dir = dir, label = album.label, fileCount = plainCount)
            }
            .sortedBy { it.label.lowercase(Locale.ROOT) }
    }

    fun runPreview(entry: EncryptedFileEntry, password: String) {
        scope.launch {
            progressText = "正在解密预览 ${entry.file.name}…"
            progressDone = 0
            progressTotal = 0
            val plainName = MyFileEncryptCodec.decryptedFileName(entry.file.name)
            val ext = plainName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val isVideo = ext in setOf("mp4", "mkv", "mov", "avi", "webm", "3gp", "m4v")
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (isVideo) {
                        val tmpDir = File(context.cacheDir, "share/encrypt_preview").apply { mkdirs() }
                        val tmpFile = File(tmpDir, "preview_${System.currentTimeMillis()}_$plainName")
                        FileInputStream(entry.file).use { input ->
                            FileOutputStream(tmpFile).use { output ->
                                MyFileEncryptCodec.decryptStreamAdaptive(input, output, password)
                            }
                        }
                        tmpFile
                    } else {
                        val baos = ByteArrayOutputStream()
                        FileInputStream(entry.file).use { input ->
                            MyFileEncryptCodec.decryptStreamAdaptive(input, baos, password)
                        }
                        val bytes = baos.toByteArray()
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            ?: error("无法解析为图片格式：$plainName")
                    }
                }
            }
            progressText = null
            result.onSuccess { obj ->
                when (obj) {
                    is Bitmap -> previewBitmap = plainName to obj
                    is File -> {
                        previewTempFiles += obj
                        val uri = FileProvider.getUriForFile(context, AppIdentity.contentAuthority, obj)
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "video/*")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching { context.startActivity(intent) }
                            .onFailure { Toast.makeText(context, "未找到可用的视频播放器", Toast.LENGTH_SHORT).show() }
                    }
                }
            }.onFailure { err ->
                val msg = if (err is AEADBadTagException) "密码错误或文件已损坏" else (err.message ?: "解密失败")
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun runDecryptEntries(entries: List<EncryptedFileEntry>, password: String, deleteEncrypted: Boolean) {
        if (entries.isEmpty()) return
        scope.launch {
            progressTotal = entries.size
            progressDone = 0
            var ok = 0
            var fail = 0
            var firstError: Throwable? = null
            withContext(Dispatchers.IO) {
                entries.forEachIndexed { idx, entry ->
                    withContext(Dispatchers.Main) {
                        progressDone = idx
                        progressText = "正在解密 (${idx + 1}/${entries.size})：${entry.file.name}"
                    }
                    val res = runCatching {
                        val restored = MyFileEncryptCodec.decryptFileToParent(entry.file, password)
                        MediaScannerConnection.scanFile(context, arrayOf(restored.absolutePath), null, null)
                        if (deleteEncrypted) FastFileShredder.shredFile(entry.file, context)
                    }
                    if (res.isSuccess) ok++ else {
                        fail++
                        if (firstError == null) firstError = res.exceptionOrNull()
                    }
                }
            }
            progressText = null
            val errHint = firstError?.let { "\n原因：${it.javaClass.simpleName}: ${it.message}" }.orEmpty()
            Toast.makeText(context, "解密完成：成功 $ok，失败 $fail$errHint", Toast.LENGTH_LONG).show()
            scanEncryptedFiles()
        }
    }

    fun runBatchEncryptFolder(target: FolderEncryptTarget, options: EncryptOptions) {
        if (!hasAllFilesAccess) {
            Toast.makeText(context, "请先点击顶部「去授权」开启所有文件访问权限", Toast.LENGTH_LONG).show()
            return
        }
        scope.launch {
            val files = withContext(Dispatchers.IO) {
                target.dir.listFiles()?.filter {
                    it.isFile && !MyFileEncryptCodec.isEncryptedFileName(it.name) && !it.name.startsWith(".")
                }.orEmpty()
            }
            if (files.isEmpty()) {
                Toast.makeText(context, "该目录没有可加密的文件", Toast.LENGTH_SHORT).show()
                return@launch
            }
            progressTotal = files.size
            progressDone = 0
            var ok = 0
            var fail = 0
            var firstError: Throwable? = null
            withContext(Dispatchers.IO) {
                val salt = MyFileEncryptCodec.generateSalt()
                val key = MyFileEncryptCodec.deriveKeyPBKDF2(options.password.toCharArray(), salt)
                files.forEachIndexed { idx, file ->
                    withContext(Dispatchers.Main) {
                        progressDone = idx
                        progressText = "正在加密 (${idx + 1}/${files.size})：${file.name}"
                    }
                    val res = runCatching {
                        MyFileEncryptCodec.encryptFileToSubfolder(
                            source = file,
                            password = options.password.toCharArray(),
                            secretLevel = options.secretLevel,
                            reusedKey = key,
                            reusedSalt = salt,
                        )
                        if (options.shredOriginals) FastFileShredder.shredFile(file, context)
                    }
                    if (res.isSuccess) ok++ else {
                        fail++
                        if (firstError == null) firstError = res.exceptionOrNull()
                    }
                }
            }
            progressText = null
            val errHint = firstError?.let { "\n原因：${it.javaClass.simpleName}: ${it.message}" }.orEmpty()
            Toast.makeText(
                context,
                "加密完成：成功 $ok，失败 $fail（输出至 ${target.dir.name}/encrypted/）$errHint",
                Toast.LENGTH_LONG,
            ).show()
            scanEncryptedFiles()
        }
    }

    if (showSecurityDialog) {
        BackHandler { showSecurityDialog = false }
        PrivateFolderSecuritySetupContent(
            modifier = Modifier.fillMaxSize().hazeSource(hazeState),
            onBack = { showSecurityDialog = false },
            onNoneSelected = {
                scope.launch {
                    VaultPasswordManager.setEncryptedFilesMode(context, GateMode.NONE)
                    currentGateMode = GateMode.NONE
                    showSecurityDialog = false
                    Toast.makeText(context, "已关闭独立验证锁", Toast.LENGTH_SHORT).show()
                }
            },
            onDeviceSecuritySelected = {
                scope.launch {
                    VaultPasswordManager.setEncryptedFilesMode(context, GateMode.DEVICE)
                    currentGateMode = GateMode.DEVICE
                    showSecurityDialog = false
                    Toast.makeText(context, "已启用设备验证（指纹 / 面容 / 锁屏）", Toast.LENGTH_SHORT).show()
                }
            },
            onCustomSecretSet = { type, secret ->
                scope.launch {
                    VaultPasswordManager.setPassword(
                        context,
                        VaultPasswordManager.ENCRYPTED_FILES_UUID,
                        secret,
                        type,
                    )
                    VaultPasswordManager.setEncryptedFilesMode(context, GateMode.CUSTOM)
                    currentGateMode = GateMode.CUSTOM
                    gateAuthType = type
                    showSecurityDialog = false
                    val label = when (type) {
                        VaultAuthType.PIN -> "PIN 码"
                        VaultAuthType.PATTERN -> "手势图案"
                        VaultAuthType.PASSWORD -> "独立密码"
                    }
                    Toast.makeText(context, "已启用$label 验证", Toast.LENGTH_SHORT).show()
                }
            },
        )
        return
    }

    Scaffold(
        topBar = {
            GalleryPageTopBar(
                title = "加密文件 (.sa / .ssa)",
                count = encryptedFiles.size.takeIf { it > 0 }?.toString(),
                onBack = {
                    if (selectedTab == 0 && currentBrowseRelPath.isNotEmpty()) {
                        currentBrowseRelPath = currentBrowseRelPath.substringBeforeLast('/', "")
                    } else {
                        eventHandler.navigateUp()
                    }
                },
                hazeState = hazeState,
                scrolled = rememberScrolledUnderTopBar(listState),
                actions = {
                    GalleryPageTopBarAction(
                        icon = Icons.Outlined.Security,
                        contentDescription = "独立验证设置",
                        onClick = { showSecurityDialog = true },
                    )
                    GalleryPageTopBarAction(
                        icon = Icons.Outlined.Refresh,
                        contentDescription = "刷新扫描",
                        onClick = { scanEncryptedFiles() },
                    )
                },
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(hazeState)
                .padding(top = padding.calculateTopPadding()),
        ) {
            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("已加密 (${encryptedFiles.size})") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("批量目录加密") })
            }
            if (!hasAllFilesAccess) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "需开启「所有文件访问权限」才能创建 encrypted/ 并写入 .sa/.ssa 文件",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            val intent = Intent(AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                            }
                            runCatching { context.startActivity(intent) }
                                .onFailure {
                                    runCatching { context.startActivity(Intent(AndroidSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                                        .onFailure { Toast.makeText(context, "请在系统设置中搜索「所有文件访问权限」手动授权", Toast.LENGTH_LONG).show() }
                                }
                        }) {
                            Text("去授权", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            if (progressText != null) {
                Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(progressText!!, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(6.dp))
                        if (progressTotal > 0) {
                            LinearProgressIndicator(
                                progress = { (progressDone.toFloat() / progressTotal).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            if (selectedTab == 0) {
                if (isScanning) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (encryptedFiles.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text(
                            text = "未扫描到 .sa / .ssa 加密文件。\n可在「批量目录加密」或大图查看器中创建（与 myFileEncrypt 完全互通，卸载 App 不丢失）。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    val rootPrefix = storageRoot?.absolutePath?.trimEnd('/').orEmpty()
                    val prefix = if (currentBrowseRelPath.isEmpty()) "" else "$currentBrowseRelPath/"
                    val childFolders = linkedMapOf<String, Int>()
                    val directFiles = mutableListOf<EncryptedFileEntry>()
                    encryptedFiles.forEach { entry ->
                        val abs = entry.file.absolutePath
                        val rel = if (rootPrefix.isNotEmpty() && abs.startsWith("$rootPrefix/")) {
                            abs.removePrefix("$rootPrefix/")
                        } else entry.file.name
                        if (prefix.isEmpty() || rel.startsWith(prefix)) {
                            val rest = rel.removePrefix(prefix)
                            val slash = rest.indexOf('/')
                            if (slash > 0) {
                                val folderName = rest.substring(0, slash)
                                childFolders[folderName] = (childFolders[folderName] ?: 0) + 1
                            } else {
                                directFiles += entry
                            }
                        }
                    }
                    val scopeFiles = encryptedFiles.filter { entry ->
                        if (prefix.isEmpty()) true
                        else {
                            val rel = if (rootPrefix.isNotEmpty() && entry.file.absolutePath.startsWith("$rootPrefix/")) {
                                entry.file.absolutePath.removePrefix("$rootPrefix/")
                            } else entry.file.name
                            rel.startsWith(prefix)
                        }
                    }

                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "breadcrumb") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (currentBrowseRelPath.isNotEmpty()) {
                                    IconButton(
                                        onClick = { currentBrowseRelPath = currentBrowseRelPath.substringBeforeLast('/', "") },
                                        modifier = Modifier.size(30.dp),
                                    ) {
                                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回上一级")
                                    }
                                }
                                Text(
                                    text = if (currentBrowseRelPath.isEmpty()) "根目录" else currentBrowseRelPath.replace("/", " / "),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        if (scopeFiles.isNotEmpty()) {
                            item(key = "batch_decrypt") {
                                OutlinedButton(
                                    onClick = { pendingBatchDecrypt = true },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(Icons.Outlined.LockOpen, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (currentBrowseRelPath.isEmpty()) "全部解密还原 (${scopeFiles.size} 个文件)"
                                        else "解密当前目录 (${scopeFiles.size} 个文件)"
                                    )
                                }
                            }
                        }
                        items(childFolders.entries.sortedBy { it.key.lowercase(Locale.ROOT) }, key = { "dir_${it.key}" }) { (folderName, count) ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    currentBrowseRelPath = if (currentBrowseRelPath.isEmpty()) folderName else "$currentBrowseRelPath/$folderName"
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(Icons.Outlined.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Column(Modifier.weight(1f)) {
                                        Text(folderName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("$count 个加密文件", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        items(directFiles, key = { it.file.absolutePath }) { entry ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    if (sessionPassword.isNotEmpty()) runPreview(entry, sessionPassword)
                                    else pendingPreviewFile = entry
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Lock,
                                        contentDescription = null,
                                        tint = if (entry.isSecret) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(entry.file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            text = "${if (entry.isSecret) "SEC2/重要" else "GCM2/普通"} · ${formatBytes(entry.sizeBytes)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    IconButton(onClick = { pendingDecryptFile = entry }) {
                                        Icon(Icons.Outlined.LockOpen, contentDescription = "解密还原")
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "hint") {
                        Text(
                            text = "点击任意目录即可批量加密，输出至该目录下的 encrypted/ 子文件夹（GCM2=.sa / SEC2=.ssa）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    items(folderTargets, key = { it.dir.absolutePath }) { target ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth().clickable { pendingFolderEncrypt = target },
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f)) {
                                    Text(target.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        text = "${target.fileCount} 个文件 · 输出至 ${target.dir.name}/encrypted/",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Icon(Icons.Outlined.Lock, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    pendingFolderEncrypt?.let { target ->
        EncryptOptionsDialog(
            title = "批量加密目录：${target.label}",
            targetDescription = "共 ${target.fileCount} 个文件，将输出至 ${target.dir.name}/encrypted/（与 myFileEncrypt 协议完全互通）",
            onDismiss = { pendingFolderEncrypt = null },
            onConfirm = { options ->
                pendingFolderEncrypt = null
                runBatchEncryptFolder(target, options)
            },
        )
    }

    pendingPreviewFile?.let { entry ->
        DecryptPasswordDialog(
            title = "解密预览",
            subtitle = entry.file.name,
            showDeleteEncrypted = false,
            initialPassword = sessionPassword,
            onDismiss = { pendingPreviewFile = null },
            onConfirm = { pwd, remember, _ ->
                if (remember) sessionPassword = pwd
                pendingPreviewFile = null
                runPreview(entry, pwd)
            },
        )
    }

    pendingDecryptFile?.let { entry ->
        DecryptPasswordDialog(
            title = "解密还原文件",
            subtitle = "将还原到上级目录：${MyFileEncryptCodec.decryptedFileName(entry.file.name)}",
            showDeleteEncrypted = true,
            initialPassword = sessionPassword,
            onDismiss = { pendingDecryptFile = null },
            onConfirm = { pwd, remember, deleteEnc ->
                if (remember) sessionPassword = pwd
                pendingDecryptFile = null
                runDecryptEntries(listOf(entry), pwd, deleteEnc)
            },
        )
    }

    if (pendingBatchDecrypt) {
        val rootPrefix = storageRoot?.absolutePath?.trimEnd('/').orEmpty()
        val prefix = if (currentBrowseRelPath.isEmpty()) "" else "$currentBrowseRelPath/"
        val targets = encryptedFiles.filter { entry ->
            if (prefix.isEmpty()) true
            else {
                val rel = if (rootPrefix.isNotEmpty() && entry.file.absolutePath.startsWith("$rootPrefix/")) {
                    entry.file.absolutePath.removePrefix("$rootPrefix/")
                } else entry.file.name
                rel.startsWith(prefix)
            }
        }
        DecryptPasswordDialog(
            title = if (currentBrowseRelPath.isEmpty()) "全部解密还原" else "解密当前目录",
            subtitle = "共 ${targets.size} 个加密文件，将按原目录逐个还原",
            showDeleteEncrypted = true,
            initialPassword = sessionPassword,
            onDismiss = { pendingBatchDecrypt = false },
            onConfirm = { pwd, remember, deleteEnc ->
                if (remember) sessionPassword = pwd
                pendingBatchDecrypt = false
                runDecryptEntries(targets, pwd, deleteEnc)
            },
        )
    }


    previewBitmap?.let { (name, bmp) ->
        Dialog(
            onDismissRequest = { previewBitmap = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.94f))
                    .clickable { previewBitmap = null },
            ) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                )
                Text(
                    text = "$name（内存解密预览，点击关闭）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 36.dp),
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024f * 1024f))
    bytes >= 1024L -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024f)
    else -> "$bytes B"
}
