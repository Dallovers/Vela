package com.dallovers.phoneagent.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dallovers.phoneagent.enabledAccessibilityPackages
import com.dallovers.phoneagent.proactive.ScreenshotWatcher
import com.dallovers.phoneagent.secondary.QuickPermissionGrantPolicy
import com.dallovers.phoneagent.secondary.ShizukuSecondaryBridge
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/**
 * Every permission gate Vela needs, in the order the guided「默认权限」pass unlocks them:
 * the runtime dialogs first, then the system pages that cannot be granted by a dialog.
 */
internal enum class QuickPermission(
    val label: String,
    /** One-line plain-language note shown under the label so the owner knows why it matters. */
    val hint: String,
    val runtime: Boolean = false,
    /** Explicit runtime permission for optional single-permission gates (null = the RUNTIME group). */
    val permission: String? = null,
    /** Optional gates are not required for Vela to work and can be left unticked by the owner. */
    val optional: Boolean = false,
) {
    RUNTIME("通知、相册、日历与麦克风", "发提醒、看相册和日历", runtime = true),
    READ_SMS("读取短信（可选；只看不消红点）", "只帮你看要紧短信，不改已读、不消红点", runtime = true, permission = Manifest.permission.READ_SMS, optional = true),
    NOTIFICATION_LISTENER("通知使用权", "读懂应用发来的通知，帮你挑出要紧事"),
    ACCESSIBILITY("无障碍操作服务", "让 Vela 能看懂屏幕并帮你点按钮"),
    ALL_FILES("所有文件访问", "直接帮你读课件、PDF 和 Word 文档"),
    BATTERY("后台运行（忽略电池优化）", "防止手机锁屏后把 Vela 关掉"),
}

/** Pure planning helpers (JVM-testable): which gates are still locked, in unlock order. */
internal object QuickPermissionPlan {
    fun pending(ready: Map<QuickPermission, Boolean>): List<QuickPermission> =
        QuickPermission.entries.filter { ready[it] != true }

    /** Locked gates among [selected], in unlock order (already-ready gates are skipped). */
    fun queue(ready: Map<QuickPermission, Boolean>, selected: Set<QuickPermission>): List<QuickPermission> =
        QuickPermission.entries.filter { it in selected && ready[it] != true }
}

/** Shell command family for [QuickPermission], shared with the privileged shell channel. */
internal fun QuickPermission.shellGrantKind(): String = when (this) {
    QuickPermission.RUNTIME -> QuickPermissionGrantPolicy.KIND_RUNTIME
    QuickPermission.READ_SMS -> QuickPermissionGrantPolicy.KIND_SMS
    QuickPermission.NOTIFICATION_LISTENER -> QuickPermissionGrantPolicy.KIND_NOTIFICATION_LISTENER
    QuickPermission.ACCESSIBILITY -> QuickPermissionGrantPolicy.KIND_ACCESSIBILITY
    QuickPermission.ALL_FILES -> QuickPermissionGrantPolicy.KIND_ALL_FILES
    QuickPermission.BATTERY -> QuickPermissionGrantPolicy.KIND_BATTERY
}

/**
 * Privileged shell bridge (Shizuku user service / loopback Wireless-ADB daemon) able to grant
 * Vela's own permission gates directly, so the owner never has to walk through Settings pages.
 * Provided once at the app root; null in previews and when no shell channel exists.
 */
internal val LocalQuickPermissionShellBridge = staticCompositionLocalOf<ShizukuSecondaryBridge?> { null }

private val PERMISSION_MENTION = Regex("权限|授权|通知使用权|通知监听|监听通知|无障碍|电池优化|所有文件|文件访问")
private val PERMISSION_OPEN = Regex("打开|开启|开一下|开下|开了|开好|开个|开权限|开全部|都开|全开|解锁|授予|允许|弄好|搞定|帮我开|给我开|把.{0,8}开(?!关)")
private val PERMISSION_CLOSE = Regex("关闭|关掉|关了|取消|撤掉|收回|别开")
private val PERMISSION_QUERY = Regex("检查|看看|看下|看一下|哪些|还差|缺|状态|怎么样|情况|多少|几项|有没有|吗|么|[?？]")
private val PERMISSION_ALL = Regex("全部|所有权限|所有授权|默认权限|一键|整套|全都")
private val PERMISSION_IMPERATIVE = Regex("帮我|替我|请|麻烦|把|给我|一键")

/**
 * Parses a chat sentence about Vela's permission gates (JVM-testable):
 * - `null`    → not a permission request; normal chat handles it;
 * - empty set → the owner is only asking about the current permission status;
 * - non-empty → the gates to unlock right now, in chat, without opening Settings.
 */
internal fun parsePermissionRequest(text: String): Set<QuickPermission>? {
    val clean = text.trim()
    if (clean.isEmpty() || !PERMISSION_MENTION.containsMatchIn(clean)) return null
    val asksOpen = PERMISSION_OPEN.containsMatchIn(clean)
    if (PERMISSION_CLOSE.containsMatchIn(clean) && !asksOpen) return null
    val questionOnly = PERMISSION_QUERY.containsMatchIn(clean) && !PERMISSION_IMPERATIVE.containsMatchIn(clean)
    val wantsOpen = asksOpen && !questionOnly
    val wantsStatus = PERMISSION_QUERY.containsMatchIn(clean)
    if (!wantsOpen && !wantsStatus) return null
    if (!wantsOpen) return emptySet()
    if (PERMISSION_ALL.containsMatchIn(clean)) return QuickPermission.entries.toSet()
    var rest = clean
    val targets = linkedSetOf<QuickPermission>()
    val listener = Regex("通知使用权|通知监听|监听通知")
    if (listener.containsMatchIn(rest)) {
        targets += QuickPermission.NOTIFICATION_LISTENER
        rest = listener.replace(rest, " ")
    }
    if (Regex("无障碍").containsMatchIn(rest)) targets += QuickPermission.ACCESSIBILITY
    if (Regex("所有文件|文件访问|文件权限|全部文件").containsMatchIn(rest)) targets += QuickPermission.ALL_FILES
    if (Regex("电池|后台运行|后台|省电").containsMatchIn(rest)) targets += QuickPermission.BATTERY
    if (Regex("短信").containsMatchIn(rest)) targets += QuickPermission.READ_SMS
    if (Regex("通知|相册|图片|日历|麦克风|录音|媒体").containsMatchIn(rest)) targets += QuickPermission.RUNTIME
    // "把权限都打开 / 开权限 / 自动开一下" with no named gate means every gate.
    return targets.ifEmpty { QuickPermission.entries.toSet() }
}

/**
 * Grants [permission] through the privileged shell channel and waits briefly for the system
 * setting / runtime grant to become effective. Returns false when no channel is connected or
 * the grant did not take effect, so the caller can fall back to the system dialog / page.
 */
internal suspend fun grantQuickPermissionViaShell(
    context: Context,
    bridge: ShizukuSecondaryBridge?,
    permission: QuickPermission,
): Boolean {
    if (bridge == null) return false
    val ran = runCatching { bridge.grantQuickPermission(permission.shellGrantKind()) }.getOrDefault(false)
    if (!ran) return false
    repeat(12) {
        if (context.isQuickPermissionReady(permission)) return true
        delay(150)
    }
    return context.isQuickPermissionReady(permission)
}

internal fun Context.hasVelaNotificationListener(): Boolean =
    Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        .orEmpty().contains(packageName)

/** Media permissions the screenshot watcher needs on this API level. */
internal fun mediaPermissionRequest(): List<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> listOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> listOf(Manifest.permission.READ_MEDIA_IMAGES)
    else -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

/** Runtime permissions that are still missing; already-granted ones are never re-asked. */
internal fun Context.missingRuntimePermissions(): List<String> = buildList {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        add(Manifest.permission.POST_NOTIFICATIONS)
    }
    if (!ScreenshotWatcher.hasPermission(this@missingRuntimePermissions)) {
        addAll(mediaPermissionRequest())
    }
    if (checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
        add(Manifest.permission.READ_CALENDAR)
    }
    if (checkSelfPermission(Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
        add(Manifest.permission.WRITE_CALENDAR)
    }
    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
        add(Manifest.permission.RECORD_AUDIO)
    }
}

internal fun Context.isQuickPermissionReady(permission: QuickPermission): Boolean = when (permission) {
    QuickPermission.RUNTIME -> missingRuntimePermissions().isEmpty()
    QuickPermission.READ_SMS ->
        checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
    QuickPermission.NOTIFICATION_LISTENER -> hasVelaNotificationListener()
    QuickPermission.ACCESSIBILITY -> enabledAccessibilityPackages().contains(packageName)
    QuickPermission.ALL_FILES -> Environment.isExternalStorageManager()
    QuickPermission.BATTERY -> getSystemService(PowerManager::class.java)
        ?.isIgnoringBatteryOptimizations(packageName) ?: true
}

/** Opens the system page where [permission] is switched on; false when no such page could open. */
internal fun Context.openQuickPermissionPage(permission: QuickPermission): Boolean = when (permission) {
    QuickPermission.RUNTIME, QuickPermission.READ_SMS -> false
    QuickPermission.NOTIFICATION_LISTENER -> startSettingsPage(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    QuickPermission.ACCESSIBILITY -> startSettingsPage(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    QuickPermission.ALL_FILES ->
        startSettingsPage(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, "package:$packageName".toUri())) ||
            startSettingsPage(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
    QuickPermission.BATTERY ->
        startSettingsPage(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri())) ||
            startSettingsPage(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
}

private fun Context.startSettingsPage(intent: Intent): Boolean = runCatching {
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}.isSuccess

/**
 * State machine behind the one-tap「默认权限」pass:
 *  1. asks every missing runtime permission in one system dialog chain;
 *  2. opens each missing settings page in order (notification listener → accessibility → all
 *     files → battery), advancing on the NEXT resume only when that gate really became ready;
 *  3. pauses with a clear remaining list when the owner backs out without granting, so the
 *     flow never nags or loops.
 */
@Stable
internal class QuickPermissionUnlocker(
    private val context: Context,
    private val onChanged: () -> Unit,
    private val launchRuntime: (Array<String>) -> Unit,
    private val scope: CoroutineScope,
    /**
     * Best-effort silent grant through the privileged shell channel (Shizuku user service /
     * loopback Wireless-ADB daemon). When it succeeds the gate is unlocked without any Settings
     * page or runtime dialog; when it fails the normal dialog / Settings-page fallback runs.
     */
    private val autoGrant: suspend (QuickPermission) -> Boolean = { false },
) {
    var running by mutableStateOf(false)
        private set
    var current by mutableStateOf<QuickPermission?>(null)
        private set
    var unlockedCount by mutableStateOf(0)
        private set
    var totalCount by mutableStateOf(0)
        private set
    var message by mutableStateOf("")
        private set

    /** Bumped on every resume / permission result so readiness is re-read and Compose recomposes. */
    var checkTick by mutableIntStateOf(0)
        private set

    private val pendingQueue = ArrayDeque<QuickPermission>()
    private var awaiting: QuickPermission? = null
    private var grantJob: Job? = null

    /** Gates that are still locked right now, in unlock order (reads [checkTick]). */
    fun missing(): List<QuickPermission> {
        // Reading checkTick makes callers recompose after every resume / permission result.
        checkTick
        return QuickPermissionPlan.pending(
            QuickPermission.entries.associateWith { context.isQuickPermissionReady(it) },
        )
    }

    /**
     * Starts the guided pass over [selected] gates (null = every gate). Only the still-locked
     * ones among them are queued, in unlock order.
     */
    fun start(selected: Set<QuickPermission>? = null, onEnableInApp: (() -> Unit)? = null) {
        if (running) return
        val wanted = selected ?: QuickPermission.entries.toSet()
        if (wanted.isEmpty()) {
            message = "先勾选要开启的权限"
            return
        }
        checkTick++
        val queue = QuickPermissionPlan.queue(
            QuickPermission.entries.associateWith { context.isQuickPermissionReady(it) },
            wanted,
        )
        if (queue.isEmpty()) {
            message = if (missing().isEmpty()) "全部权限已经开好了，不用再开" else "选好的权限已经开好了"
            onChanged()
            return
        }
        // Turning on Vela's own result/reminder switch only matters when notifications are asked for.
        if (QuickPermission.RUNTIME in wanted) onEnableInApp?.invoke()
        pendingQueue.clear()
        pendingQueue.addAll(queue)
        running = true
        unlockedCount = 0
        totalCount = queue.size
        message = ""
        advance()
    }

    fun stop() {
        if (!running) return
        grantJob?.cancel()
        grantJob = null
        awaiting = null
        current = null
        running = false
        message = remainingHint("已停止")
        onChanged()
    }

    /** Result of the runtime permission dialogs (the grouped RUNTIME gate or an optional single one). */
    fun onRuntimeResult(@Suppress("UNUSED_PARAMETER") granted: Map<String, Boolean>) {
        val step = awaiting ?: return
        if (!running || !step.runtime) return
        awaiting = null
        checkTick++
        if (context.isQuickPermissionReady(step)) {
            complete(step)
        } else {
            fail(if (step == QuickPermission.RUNTIME) "有些系统权限没有允许" else "「${step.label}」还没有开启")
        }
    }

    /** Every ON_RESUME: returning from a settings page advances the pass or pauses it. */
    fun onAppResumed() {
        checkTick++
        val step = awaiting ?: return
        if (step.runtime) return
        awaiting = null
        if (context.isQuickPermissionReady(step)) complete(step) else fail("「${step.label}」还没有开启")
    }

    private fun advance() {
        while (true) {
            val step = pendingQueue.firstOrNull()
            if (step == null) {
                finish()
                return
            }
            if (context.isQuickPermissionReady(step)) {
                pendingQueue.removeFirst()
                continue
            }
            current = step
            awaiting = step
            val previous = grantJob
            grantJob = scope.launch {
                // Ensure `grantJob = ...` is assigned before anything (even synchronous paths) can
                // call complete() → advance() again.
                yield()
                val granted = runCatching { autoGrant(step) }.getOrDefault(false)
                if (!running || awaiting != step) return@launch
                if (granted || context.isQuickPermissionReady(step)) {
                    grantJob = null
                    complete(step)
                    return@launch
                }
                if (step.runtime) {
                    val ask = when (step) {
                        QuickPermission.RUNTIME -> context.missingRuntimePermissions()
                        else -> listOfNotNull(step.permission).filter {
                            context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
                        }
                    }
                    if (ask.isEmpty()) {
                        pendingQueue.removeFirst()
                        awaiting = null
                        current = null
                        grantJob = null
                        advance()
                        return@launch
                    }
                    launchRuntime(ask.toTypedArray())
                } else if (!context.openQuickPermissionPage(step)) {
                    grantJob = null
                    fail("无法自动打开「${step.label}」的开关页")
                }
            }
            if (previous != null && previous !== grantJob) previous.cancel()
            return
        }
    }

    private fun complete(step: QuickPermission) {
        grantJob = null
        pendingQueue.remove(step)
        unlockedCount = (unlockedCount + 1).coerceAtMost(totalCount)
        current = null
        onChanged()
        advance()
    }

    private fun finish() {
        grantJob = null
        current = null
        awaiting = null
        running = false
        unlockedCount = totalCount
        checkTick++
        message = if (missing().isEmpty()) "全部权限已开好 ✓" else "选好的 $totalCount 项已开好 ✓"
        onChanged()
    }

    private fun fail(reason: String) {
        grantJob = null
        awaiting = null
        current = null
        running = false
        message = remainingHint(reason)
        onChanged()
    }

    private fun remainingHint(reason: String): String {
        val left = missing()
        return if (left.isEmpty()) "全部权限已开好 ✓"
        else "$reason，还有 ${left.size} 项没开：${left.joinToString("、") { it.label }}。随时可以再点「一键开启全部权限」"
    }
}

/** Wires [QuickPermissionUnlocker] to the activity result launcher and lifecycle. */
@Composable
internal fun rememberQuickPermissionUnlocker(onChanged: () -> Unit = {}): QuickPermissionUnlocker {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val shellBridge = LocalQuickPermissionShellBridge.current
    val latestOnChanged by rememberUpdatedState(onChanged)
    val launcherSlot = remember(Unit) {
        arrayOfNulls<ManagedActivityResultLauncher<Array<String>, Map<String, Boolean>>>(1)
    }
    val unlockerSlot = remember(Unit) { arrayOfNulls<QuickPermissionUnlocker>(1) }
    val unlocker = remember(context, shellBridge) {
        QuickPermissionUnlocker(
            context = context,
            onChanged = { latestOnChanged() },
            launchRuntime = { permissions -> launcherSlot[0]?.launch(permissions) },
            scope = scope,
            autoGrant = { permission -> grantQuickPermissionViaShell(context, shellBridge, permission) },
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        unlockerSlot[0]?.onRuntimeResult(result)
    }
    SideEffect {
        launcherSlot[0] = launcher
        unlockerSlot[0] = unlocker
    }
    DisposableEffect(lifecycleOwner, unlocker) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) unlocker.onAppResumed()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return unlocker
}

/**
 * One-tap「默认权限」block: unlock everything Vela needs in a single guided pass. Solid theme
 * tokens only (mint container when done, elevated surface while something is still locked).
 */
@Composable
internal fun VelaQuickUnlockBlock(
    modifier: Modifier = Modifier,
    onChanged: () -> Unit = {},
    onEnableInAppNotifications: (() -> Unit)? = null,
    sharedUnlocker: QuickPermissionUnlocker? = null,
) {
    if (sharedUnlocker == null) {
        val unlocker = rememberQuickPermissionUnlocker(onChanged = onChanged)
        QuickUnlockBlockContent(unlocker, modifier, onEnableInAppNotifications)
    } else {
        QuickUnlockBlockContent(sharedUnlocker, modifier, onEnableInAppNotifications)
    }
}

@Composable
private fun QuickUnlockBlockContent(
    unlocker: QuickPermissionUnlocker,
    modifier: Modifier = Modifier,
    onEnableInAppNotifications: (() -> Unit)? = null,
) {
    val colors = VelaThemeTokens.colors
    val missing = unlocker.missing()
    val missingSet = missing.toSet()
    val allReady = missing.isEmpty()
    // All gates ticked by default, so the plain「一键解锁全部权限」path needs no extra taps.
    var chosen by remember { mutableStateOf(QuickPermission.entries.toSet()) }
    val chosenPending = missing.filter { it in chosen }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = if (allReady) "默认权限：全部已开启"
                else "默认权限：还有 ${missing.size} 项没开，已勾选 ${chosenPending.size} 项"
            },
        shape = RoundedCornerShape(14.dp),
        color = if (allReady) colors.mintContainer else colors.surfaceElevated,
        border = BorderStroke(
            1.dp,
            if (allReady) colors.mintPulse.copy(alpha = 0.45f) else colors.outlineSubtle,
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "默认权限",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (allReady) colors.onMintContainer else colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (allReady) "全部已开启" else "还有 ${missing.size} 项没开",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (allReady) colors.onMintContainer else colors.warning,
                )
            }
            Text(
                text = if (allReady) {
                    "需要的权限都开好了，Vela 可以完整帮你了。"
                } else {
                    "勾选要开启的权限（默认全选）。点下面的按钮：能自动开的会直接帮你开好，不用去系统设置；其余会弹出授权或打开对应开关页。"
                },
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                color = if (allReady) colors.onMintContainer.copy(alpha = 0.85f) else colors.textSecondary,
            )
            if (!allReady && !unlocker.running) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    QuickPermission.entries.forEach { permission ->
                        val ready = permission !in missingSet
                        val checked = permission in chosen
                        Surface(
                            onClick = {
                                if (!ready) {
                                    chosen = if (checked) chosen - permission else chosen + permission
                                }
                            },
                            enabled = !ready,
                            shape = RoundedCornerShape(10.dp),
                            color = if (checked && !ready) colors.mintContainer else colors.bgCanvas,
                            border = BorderStroke(
                                1.dp,
                                if (checked && !ready) colors.mintPulse.copy(alpha = 0.45f) else colors.outlineSubtle,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics {
                                    contentDescription = when {
                                        ready -> "${permission.label}：已开启"
                                        checked -> "${permission.label}：已勾选"
                                        else -> "${permission.label}：未勾选"
                                    }
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(5.dp),
                                    color = if (checked && !ready) colors.mintPulse else colors.bgCanvas,
                                    border = BorderStroke(
                                        1.dp,
                                        if (checked && !ready) colors.mintPulse else colors.outlineSubtle,
                                    ),
                                ) {
                                    Text(
                                        text = if (checked && !ready) "✓" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.onMintPulse,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.width(16.dp),
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(1.dp),
                                ) {
                                    Text(
                                        text = permission.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (checked && !ready) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (ready) colors.textSecondary else colors.textPrimary,
                                    )
                                    Text(
                                        text = permission.hint,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary,
                                    )
                                }
                                if (ready) {
                                    Text(
                                        text = "已开启",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            when {
                unlocker.running -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 1.8.dp,
                            color = colors.mintPulse,
                        )
                        Text(
                            text = "正在开启 ${(unlocker.unlockedCount + 1).coerceAtMost(unlocker.totalCount)}/${unlocker.totalCount}"
                                + " · ${unlocker.current?.label.orEmpty()}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { unlocker.stop() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text("停止", color = colors.textSecondary)
                        }
                    }
                }
                !allReady -> {
                    val canUnlock = chosenPending.isNotEmpty()
                    Surface(
                        onClick = { unlocker.start(chosenPending.toSet(), onEnableInAppNotifications) },
                        enabled = canUnlock,
                        shape = RoundedCornerShape(999.dp),
                        color = if (canUnlock) colors.mintPulse else colors.outlineSubtle,
                        modifier = Modifier.semantics {
                            contentDescription = if (chosenPending.size == missing.size) {
                                "一键开启全部权限（默认权限）"
                            } else {
                                "开启选好的 ${chosenPending.size} 项权限"
                            }
                        },
                    ) {
                        Text(
                            text = when {
                                !canUnlock -> "先勾选要开启的权限"
                                chosenPending.size == missing.size -> "一键开启全部权限"
                                else -> "开启选好的 ${chosenPending.size} 项"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (canUnlock) colors.onMintPulse else colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
            if (unlocker.message.isNotBlank()) {
                Text(
                    text = unlocker.message,
                    style = MaterialTheme.typography.labelSmall.copy(lineHeight = 16.sp),
                    color = if (allReady) colors.onMintContainer else colors.textSecondary,
                )
            }
        }
    }
}

/**
 * Slim solid pill for chat composers: shows how many permission gates are ready and toggles the
 * in-chat permission panel, so permissions can be changed right inside the conversation without
 * walking through Settings.
 */
@Composable
internal fun VelaPermissionPill(
    readyCount: Int,
    totalCount: Int,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val allReady = readyCount >= totalCount
    val container = if (allReady || active) colors.mintContainer else colors.warningContainer
    val content = if (allReady || active) colors.onMintContainer else colors.warning
    val border = if (allReady || active) colors.mintPulse.copy(alpha = 0.45f) else colors.warning.copy(alpha = 0.35f)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = container,
        border = BorderStroke(1.dp, border),
        modifier = modifier.semantics {
            contentDescription = if (allReady) {
                "权限都开好了，点按查看权限"
            } else {
                "权限 $readyCount/$totalCount 已开启，点按在聊天里设置"
            }
        },
    ) {
        Text(
            text = when {
                allReady -> "权限已开好"
                active -> "权限 $readyCount/$totalCount · 收起"
                else -> "权限 $readyCount/$totalCount · 去开启"
            },
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = content,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}
