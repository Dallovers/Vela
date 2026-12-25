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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

/**
 * Every permission gate Vela needs, in the order the guided「默认权限」pass unlocks them:
 * the runtime dialogs first, then the system pages that cannot be granted by a dialog.
 */
internal enum class QuickPermission(
    val label: String,
    val runtime: Boolean = false,
    /** Explicit runtime permission for optional single-permission gates (null = the RUNTIME group). */
    val permission: String? = null,
    /** Optional gates are not required for Vela to work and can be left unticked by the owner. */
    val optional: Boolean = false,
) {
    RUNTIME("通知、相册、日历与麦克风", runtime = true),
    READ_SMS("读取短信（只读，可选；不消红点）", runtime = true, permission = Manifest.permission.READ_SMS, optional = true),
    NOTIFICATION_LISTENER("通知使用权"),
    ACCESSIBILITY("无障碍操作服务"),
    ALL_FILES("所有文件访问"),
    BATTERY("后台运行（忽略电池优化）"),
}

/** Pure planning helpers (JVM-testable): which gates are still locked, in unlock order. */
internal object QuickPermissionPlan {
    fun pending(ready: Map<QuickPermission, Boolean>): List<QuickPermission> =
        QuickPermission.entries.filter { ready[it] != true }

    /** Locked gates among [selected], in unlock order (already-ready gates are skipped). */
    fun queue(ready: Map<QuickPermission, Boolean>, selected: Set<QuickPermission>): List<QuickPermission> =
        QuickPermission.entries.filter { it in selected && ready[it] != true }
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
            message = "先勾选要解锁的权限"
            return
        }
        checkTick++
        val queue = QuickPermissionPlan.queue(
            QuickPermission.entries.associateWith { context.isQuickPermissionReady(it) },
            wanted,
        )
        if (queue.isEmpty()) {
            message = if (missing().isEmpty()) "全部权限已经解锁，无需再开启" else "所选权限已经解锁"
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
            if (step.runtime) {
                val ask = when (step) {
                    QuickPermission.RUNTIME -> context.missingRuntimePermissions()
                    else -> listOfNotNull(step.permission).filter {
                        context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
                    }
                }
                if (ask.isEmpty()) {
                    pendingQueue.removeFirst()
                    continue
                }
                awaiting = step
                launchRuntime(ask.toTypedArray())
            } else {
                awaiting = step
                if (!context.openQuickPermissionPage(step)) {
                    awaiting = null
                    fail("无法自动打开「${step.label}」的开关页")
                }
            }
            return
        }
    }

    private fun complete(step: QuickPermission) {
        pendingQueue.remove(step)
        unlockedCount = (unlockedCount + 1).coerceAtMost(totalCount)
        current = null
        onChanged()
        advance()
    }

    private fun finish() {
        current = null
        awaiting = null
        running = false
        unlockedCount = totalCount
        checkTick++
        message = if (missing().isEmpty()) "全部权限已解锁 ✓" else "所选 $totalCount 项已解锁 ✓"
        onChanged()
    }

    private fun fail(reason: String) {
        awaiting = null
        current = null
        running = false
        message = remainingHint(reason)
        onChanged()
    }

    private fun remainingHint(reason: String): String {
        val left = missing()
        return if (left.isEmpty()) "全部权限已解锁 ✓"
        else "$reason，还有 ${left.size} 项未解锁：${left.joinToString("、") { it.label }}。随时可以再点「一键解锁全部权限」"
    }
}

/** Wires [QuickPermissionUnlocker] to the activity result launcher and lifecycle. */
@Composable
internal fun rememberQuickPermissionUnlocker(onChanged: () -> Unit = {}): QuickPermissionUnlocker {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnChanged by rememberUpdatedState(onChanged)
    val launcherSlot = remember(Unit) {
        arrayOfNulls<ManagedActivityResultLauncher<Array<String>, Map<String, Boolean>>>(1)
    }
    val unlockerSlot = remember(Unit) { arrayOfNulls<QuickPermissionUnlocker>(1) }
    val unlocker = remember(context) {
        QuickPermissionUnlocker(
            context = context,
            onChanged = { latestOnChanged() },
            launchRuntime = { permissions -> launcherSlot[0]?.launch(permissions) },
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
fun VelaQuickUnlockBlock(
    modifier: Modifier = Modifier,
    onChanged: () -> Unit = {},
    onEnableInAppNotifications: (() -> Unit)? = null,
) {
    val colors = VelaThemeTokens.colors
    val unlocker = rememberQuickPermissionUnlocker(onChanged = onChanged)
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
                contentDescription = if (allReady) "默认权限：全部已解锁"
                else "默认权限：还有 ${missing.size} 项未解锁，已勾选 ${chosenPending.size} 项"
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
                    text = if (allReady) "全部已解锁" else "还有 ${missing.size} 项未解锁",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (allReady) colors.onMintContainer else colors.warning,
                )
            }
            Text(
                text = if (allReady) {
                    "通知、相册、日历、麦克风、通知使用权、无障碍、文件与后台运行都已打开，Vela 可以完整工作。"
                } else {
                    "勾选要解锁的权限（默认全选），一次点击即先弹系统授权，再依次打开对应开关页，按提示允许即可。"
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
                                        ready -> "${permission.label}：已解锁"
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
                                Text(
                                    text = permission.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (checked && !ready) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (ready) colors.textSecondary else colors.textPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                if (ready) {
                                    Text(
                                        text = "已解锁",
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
                            text = "正在解锁 ${(unlocker.unlockedCount + 1).coerceAtMost(unlocker.totalCount)}/${unlocker.totalCount}"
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
                                "一键解锁全部权限（默认权限）"
                            } else {
                                "解锁所选 ${chosenPending.size} 项权限"
                            }
                        },
                    ) {
                        Text(
                            text = when {
                                !canUnlock -> "先勾选要解锁的权限"
                                chosenPending.size == missing.size -> "一键解锁全部权限"
                                else -> "解锁所选 ${chosenPending.size} 项"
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
