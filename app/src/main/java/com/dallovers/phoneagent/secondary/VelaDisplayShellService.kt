package com.dallovers.phoneagent.secondary

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.Display
import android.view.Surface
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Privileged Shizuku UserService (runs in shell uid=2000) responsible for:
 * 1) Creating / destroying untethered virtual secondary displays locally on device;
 * 2) Launching apps onto a specific displayId without hitting OEM background restrictions;
 * 3) Dispatching display-scoped key events (BACK / HOME) without touching the main display.
 */
class VelaDisplayShellService : IVelaDisplayShellService.Stub {
    private val context: Context?

    @Suppress("unused")
    constructor() {
        this.context = null
    }

    @Suppress("unused")
    constructor(context: Context) {
        this.context = context
    }

    private val lock = Any()
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var previewSurface: Surface? = null
    private var readerThread: HandlerThread? = null
    private var managedOverlayDisplayId: Int? = null

    override fun createVirtualDisplay(name: String, width: Int, height: Int, densityDpi: Int): Int {
        synchronized(lock) {
            val safeWidth = width.coerceIn(360, 1440)
            val safeHeight = height.coerceIn(480, 2880)
            val safeDpi = densityDpi.coerceIn(160, 560)
            val safeName = name.ifBlank { "VelaVirtualDisplay" }.take(40)

            // Reuse existing live managed display if still valid.
            virtualDisplay?.display?.takeIf { it.isValid }?.let { return it.displayId }
            managedOverlayDisplayId?.let { existingId ->
                val dm = resolveDisplayManager()
                if (dm?.getDisplay(existingId)?.isValid == true) return existingId
                managedOverlayDisplayId = null
            }

            releaseVirtualDisplayLocked()
            reapStaleSiblingProcessesLocked()

            // Strategy 1: Native trusted VirtualDisplay (zero overlay window on main screen).
            val dm = resolveDisplayManager()
            if (dm != null) {
                val created = createDirectVirtualDisplayLocked(dm, safeName, safeWidth, safeHeight, safeDpi)
                if (created != null && created > Display.DEFAULT_DISPLAY) {
                    return created
                }
            }

            // Strategy 2: Android system overlay secondary display fallback via shell settings.
            val spec = "${safeWidth}x${safeHeight}/$safeDpi"
            val beforeIds = dm?.displays?.map { it.displayId }?.toSet().orEmpty()
            val result = runAllowlistedCommand(SecondaryShellCommandPolicy.buildOverlayCreateCommand(spec))
            if (result.exitCode == 0 && dm != null) {
                val deadline = System.currentTimeMillis() + 2500L
                while (System.currentTimeMillis() < deadline) {
                    val added = dm.displays.firstOrNull {
                        it.displayId != Display.DEFAULT_DISPLAY && it.isValid && it.displayId !in beforeIds
                    }
                    if (added != null) {
                        managedOverlayDisplayId = added.displayId
                        return added.displayId
                    }
                    runCatching { Thread.sleep(150) }
                }
            }
            return -1
        }
    }

    override fun destroyVirtualDisplay(displayId: Int): Boolean {
        synchronized(lock) {
            var destroyed = false
            val currentId = virtualDisplay?.display?.displayId
            if (currentId != null && (displayId <= 0 || currentId == displayId)) {
                releaseVirtualDisplayLocked()
                destroyed = true
            }
            if (managedOverlayDisplayId != null && (displayId <= 0 || managedOverlayDisplayId == displayId)) {
                runAllowlistedCommand(SecondaryShellCommandPolicy.buildOverlayDestroyCommand())
                managedOverlayDisplayId = null
                destroyed = true
            }
            if (reapStaleSiblingProcessesLocked()) {
                destroyed = true
            }
            return destroyed
        }
    }

    override fun getActiveVirtualDisplayId(): Int {
        synchronized(lock) {
            virtualDisplay?.display?.takeIf { it.isValid }?.let { return it.displayId }
            managedOverlayDisplayId?.let { id ->
                val dm = resolveDisplayManager()
                if (dm?.getDisplay(id)?.isValid == true) return id
                managedOverlayDisplayId = null
            }
            return -1
        }
    }

    override fun attachPreviewSurface(displayId: Int, surface: Surface?): Boolean {
        synchronized(lock) {
            val vd = virtualDisplay ?: return false
            val currentDisplay = vd.display ?: return false
            if (!currentDisplay.isValid) return false
            if (displayId > 0 && currentDisplay.displayId != displayId) return false
            if (surface == null || !surface.isValid) return false
            return runCatching {
                vd.surface = surface
                if (previewSurface !== surface) {
                    runCatching { previewSurface?.release() }
                    previewSurface = surface
                }
                true
            }.getOrDefault(false)
        }
    }

    override fun detachPreviewSurface(displayId: Int): Boolean {
        synchronized(lock) {
            val vd = virtualDisplay ?: return false
            val currentDisplay = vd.display
            if (displayId > 0 && currentDisplay != null && currentDisplay.displayId != displayId) return false
            return runCatching {
                val fallback = imageReader?.surface
                if (fallback != null && fallback.isValid) {
                    vd.surface = fallback
                }
                runCatching { previewSurface?.release() }
                previewSurface = null
                true
            }.getOrDefault(false)
        }
    }

    override fun launchPackageOnDisplay(displayId: Int, packageName: String, componentName: String?): String {
        val cmd = SecondaryShellCommandPolicy.buildLaunchCommand(displayId, packageName, componentName)
        val result = runAllowlistedCommand(cmd)
        return if (result.exitCode == 0) {
            "OK:${result.output}"
        } else {
            "ERR(${result.exitCode}):${result.output}"
        }
    }

    override fun launchSettingsOnDisplay(displayId: Int): String {
        val cmd = SecondaryShellCommandPolicy.buildSettingsLaunchCommand(displayId)
        val result = runAllowlistedCommand(cmd)
        return if (result.exitCode == 0) {
            "OK:${result.output}"
        } else {
            "ERR(${result.exitCode}):${result.output}"
        }
    }

    override fun sendKeyEventOnDisplay(displayId: Int, keyCode: Int): Boolean {
        val cmd = SecondaryShellCommandPolicy.buildKeyEventCommand(displayId, keyCode)
        return runAllowlistedCommand(cmd).exitCode == 0
    }

    override fun injectTapOnDisplay(displayId: Int, x: Int, y: Int): Boolean {
        val cmd = SecondaryShellCommandPolicy.buildTapCommand(displayId, x, y)
        return runAllowlistedCommand(cmd).exitCode == 0
    }

    override fun injectSwipeOnDisplay(displayId: Int, startX: Int, startY: Int, endX: Int, endY: Int, durationMs: Int): Boolean {
        val cmd = SecondaryShellCommandPolicy.buildSwipeCommand(displayId, startX, startY, endX, endY, durationMs)
        return runAllowlistedCommand(cmd).exitCode == 0
    }

    override fun pasteTextOnDisplay(displayId: Int, text: String): Boolean {
        if (displayId <= Display.DEFAULT_DISPLAY || text.isEmpty()) return false
        val shellCtx = resolveShellContext() ?: return false
        var clipSet = false
        val latch = CountDownLatch(1)
        val mainLooper = Looper.getMainLooper()
        if (mainLooper != null) {
            Handler(mainLooper).post {
                clipSet = runCatching {
                    val cm = shellCtx.getSystemService(ClipboardManager::class.java)
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("vela_secondary_input", text))
                        true
                    } else false
                }.onFailure { err ->
                    Log.w("VelaDisplayShell", "setPrimaryClip failed: ${err.message}")
                }.getOrDefault(false)
                latch.countDown()
            }
            latch.await(2, TimeUnit.SECONDS)
        }
        if (!clipSet) return false
        runCatching { Thread.sleep(80) }
        val pasteCmd = SecondaryShellCommandPolicy.buildKeyEventCommand(displayId, KEYCODE_PASTE)
        return runAllowlistedCommand(pasteCmd).exitCode == 0
    }

    override fun moveTopTaskToMainDisplay(sourceDisplayId: Int): String {
        if (sourceDisplayId <= Display.DEFAULT_DISPLAY) return "ERR:invalid_display"
        val listResult = runAllowlistedCommand(
            command = SecondaryShellCommandPolicy.buildStackListCommand(),
            maxOutputChars = 200_000,
        )
        if (listResult.exitCode != 0) {
            return "ERR:stack_list(${listResult.exitCode}):${listResult.output.take(200)}"
        }
        val rootTaskId = SecondaryShellCommandPolicy.parseTopRootTaskIdOnDisplay(listResult.output, sourceDisplayId)
            ?: return "ERR:no_task_on_display_$sourceDisplayId"
        val moveResult = runAllowlistedCommand(
            command = SecondaryShellCommandPolicy.buildMoveStackToMainDisplayCommand(rootTaskId),
        )
        return if (moveResult.exitCode == 0) {
            Log.i("VelaDisplayShell", "Moved RootTask #$rootTaskId from display #$sourceDisplayId to Display #0")
            "OK:moved_task=$rootTaskId"
        } else {
            "ERR:move_stack(${moveResult.exitCode}):${moveResult.output.take(200)}"
        }
    }

    override fun grantQuickPermission(kind: String): String {
        val pkg = context?.packageName ?: return "ERR:no_context"
        val granted = QuickPermissionGrantPolicy.grant(kind, pkg) { command ->
            val result = runAllowlistedCommand(command, maxOutputChars = 2000)
            QuickPermissionCommandResult(result.exitCode, result.output)
        }
        return if (granted) "OK:$kind" else "ERR:$kind"
    }

    override fun destroy() {
        synchronized(lock) {
            releaseVirtualDisplayLocked()
            if (managedOverlayDisplayId != null) {
                runCatching { runAllowlistedCommand(SecondaryShellCommandPolicy.buildOverlayDestroyCommand()) }
                managedOverlayDisplayId = null
            }
        }
        exitProcess(0)
    }

    private fun createDirectVirtualDisplayLocked(
        dm: DisplayManager,
        name: String,
        width: Int,
        height: Int,
        dpi: Int,
    ): Int? {
        val thread = HandlerThread("VelaVirtualDisplayDrain").apply { start() }
        val handler = Handler(thread.looper)
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader.setOnImageAvailableListener({ r ->
            runCatching { r.acquireLatestImage()?.close() }
        }, handler)

        // Progressively try trusted/touch/IME-enabled flag combinations across Android 11-17.
        val flagSets = listOf(
            FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH or
                FLAG_ROTATES_WITH_CONTENT or FLAG_DESTROY_CONTENT_ON_REMOVAL or
                FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS or FLAG_TRUSTED,
            FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH or
                FLAG_ROTATES_WITH_CONTENT or FLAG_DESTROY_CONTENT_ON_REMOVAL or FLAG_TRUSTED,
            FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH or
                FLAG_DESTROY_CONTENT_ON_REMOVAL or FLAG_TRUSTED,
            FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_DESTROY_CONTENT_ON_REMOVAL,
        )

        for (flags in flagSets) {
            val created = runCatching {
                dm.createVirtualDisplay(name, width, height, dpi, reader.surface, flags)
            }.onFailure { err ->
                Log.w("VelaDisplayShell", "createVirtualDisplay flags=$flags failed: ${err.javaClass.simpleName}: ${err.message}")
            }.getOrNull()
            if (created != null && created.display != null && created.display.isValid) {
                readerThread = thread
                imageReader = reader
                virtualDisplay = created
                Log.i("VelaDisplayShell", "createVirtualDisplay succeeded id=${created.display.displayId} flags=$flags")
                return created.display.displayId
            }
            runCatching { created?.release() }
        }

        runCatching { reader.close() }
        runCatching { thread.quitSafely() }
        return null
    }

    private fun releaseVirtualDisplayLocked() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { previewSurface?.release() }
        previewSurface = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { readerThread?.quitSafely() }
        readerThread = null
    }

    /**
     * Cleans up any stale previous `:vela_display_shell` sibling process (same shell uid=2000)
     * that may still hold an orphaned VelaVirtualDisplay after an app reinstall or restart.
     */
    private fun reapStaleSiblingProcessesLocked(): Boolean {
        val myPid = Process.myPid()
        var reaped = false
        runCatching {
            File("/proc").listFiles()?.forEach { entry ->
                val pid = entry.name.toIntOrNull() ?: return@forEach
                if (pid == myPid) return@forEach
                val cmdline = runCatching {
                    File(entry, "cmdline").readText().replace('\u0000', ' ').trim()
                }.getOrDefault("")
                if (cmdline.endsWith(":vela_display_shell")) {
                    Log.i("VelaDisplayShell", "Reaping stale sibling shell process pid=$pid ($cmdline)")
                    Process.killProcess(pid)
                    reaped = true
                }
            }
        }
        if (reaped) {
            runCatching { Thread.sleep(180) }
        }
        return reaped
    }

    private fun resolveShellContext(): Context? {
        val base = context ?: return null
        return runCatching {
            base.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY)
        }.getOrNull() ?: base
    }

    private fun resolveDisplayManager(): DisplayManager? {
        val base = context ?: return null
        val shellCtx = resolveShellContext() ?: base
        return shellCtx.getSystemService(DisplayManager::class.java)
            ?: base.getSystemService(DisplayManager::class.java)
    }

    private data class CommandOutput(val exitCode: Int, val output: String)

    private fun runAllowlistedCommand(command: List<String>, maxOutputChars: Int = 500): CommandOutput {
        return runCatching {
            val process = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor(5, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return CommandOutput(-1, "command timeout")
            }
            val text = process.inputStream.bufferedReader().use { it.readText() }.trim().take(maxOutputChars)
            CommandOutput(process.exitValue(), text)
        }.getOrElse { error ->
            CommandOutput(-1, error.message ?: "exec failed")
        }
    }

    private companion object {
        const val FLAG_PUBLIC = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
        const val FLAG_OWN_CONTENT_ONLY = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        const val FLAG_SUPPORTS_TOUCH = 1 shl 6
        const val FLAG_ROTATES_WITH_CONTENT = 1 shl 7
        const val FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
        const val FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS = 1 shl 9
        const val FLAG_TRUSTED = 1 shl 10
        const val KEYCODE_PASTE = 279
    }
}
