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
import android.view.Display
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Standalone privileged daemon launched by Vela's built-in Wireless ADB client via `app_process`
 * under `uid=2000` (shell). Zero dependency on any third-party Shizuku app.
 *
 * Security invariants:
 * - Listens strictly on loopback `127.0.0.1`.
 * - Authenticates every JSON-line RPC request with a per-install 256-bit random hex token.
 * - Executes only allowlisted commands validated by [SecondaryShellCommandPolicy].
 */
class VelaShellDaemonMain private constructor(
    private val authToken: String,
    private val listenPort: Int,
    private val shellContext: Context?,
) {
    private val lock = Any()
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var readerThread: HandlerThread? = null
    private var managedOverlayDisplayId: Int? = null
    @Volatile
    private var running = true
    @Volatile
    private var lastActivityAtMs = System.currentTimeMillis()

    fun startServerThread() {
        reapStaleSiblingDaemonsLocked()
        startOrphanDisplayWatchdogThread()
        Thread({
            var server: ServerSocket? = null
            try {
                server = ServerSocket(listenPort, 16, InetAddress.getByName("127.0.0.1")).apply {
                    reuseAddress = true
                }
                while (running) {
                    val client = runCatching { server.accept() }.getOrNull() ?: continue
                    Thread({ handleClient(client) }, "VelaDaemonClient").start()
                }
            } catch (_: Throwable) {
                // Port bind failure or shutdown; exit cleanly so caller can retry.
            } finally {
                runCatching { server?.close() }
                synchronized(lock) { releaseVirtualDisplayLocked() }
                exitProcess(0)
            }
        }, "VelaDaemonServer").start()
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 10_000
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))
                val writer = BufferedWriter(OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8))
                val line = reader.readLine() ?: return
                val response = dispatchRequest(line)
                writer.write(response.toString())
                writer.newLine()
                writer.flush()
            }
        }
    }

    private fun dispatchRequest(rawLine: String): JSONObject {
        val req = runCatching { JSONObject(rawLine) }.getOrNull()
            ?: return JSONObject().put("ok", false).put("error", "invalid_json")
        val providedToken = req.optString("token", "")
        if (!constantTimeEquals(authToken, providedToken)) {
            return JSONObject().put("ok", false).put("error", "unauthorized")
        }
        lastActivityAtMs = System.currentTimeMillis()
        val op = req.optString("op", "")
        return when (op) {
            "ping" -> JSONObject()
                .put("ok", true)
                .put("pid", Process.myPid())
                .put("activeDisplayId", getActiveVirtualDisplayId())
            "active_display" -> JSONObject()
                .put("ok", true)
                .put("displayId", getActiveVirtualDisplayId())
            "create_display" -> {
                val id = createVirtualDisplay(
                    name = req.optString("name", "VelaVirtualDisplay"),
                    width = req.optInt("width", 720),
                    height = req.optInt("height", 1280),
                    densityDpi = req.optInt("dpi", 280),
                )
                JSONObject().put("ok", id > 0).put("displayId", id)
            }
            "destroy_display" -> {
                val destroyed = destroyVirtualDisplay(req.optInt("displayId", -1))
                JSONObject().put("ok", true).put("destroyed", destroyed)
            }
            "launch_package" -> {
                val displayId = req.optInt("displayId", -1)
                val pkg = req.optString("packageName", "")
                val cmp = req.optString("componentName", "").takeIf { it.isNotBlank() }
                val cmd = runCatching { SecondaryShellCommandPolicy.buildLaunchCommand(displayId, pkg, cmp) }.getOrNull()
                    ?: return JSONObject().put("ok", false).put("error", "invalid_launch_args")
                val res = runAllowlistedCommand(cmd)
                JSONObject().put("ok", res.exitCode == 0).put("output", res.output)
            }
            "launch_settings" -> {
                val displayId = req.optInt("displayId", -1)
                val cmd = runCatching { SecondaryShellCommandPolicy.buildSettingsLaunchCommand(displayId) }.getOrNull()
                    ?: return JSONObject().put("ok", false).put("error", "invalid_display")
                val res = runAllowlistedCommand(cmd)
                JSONObject().put("ok", res.exitCode == 0).put("output", res.output)
            }
            "key_event" -> {
                val displayId = req.optInt("displayId", -1)
                val keyCode = req.optInt("keyCode", -1)
                val cmd = runCatching { SecondaryShellCommandPolicy.buildKeyEventCommand(displayId, keyCode) }.getOrNull()
                    ?: return JSONObject().put("ok", false).put("error", "invalid_key_event")
                val res = runAllowlistedCommand(cmd)
                JSONObject().put("ok", res.exitCode == 0).put("output", res.output)
            }
            "tap" -> {
                val displayId = req.optInt("displayId", -1)
                val x = req.optInt("x", -1)
                val y = req.optInt("y", -1)
                val cmd = runCatching { SecondaryShellCommandPolicy.buildTapCommand(displayId, x, y) }.getOrNull()
                    ?: return JSONObject().put("ok", false).put("error", "invalid_tap")
                val res = runAllowlistedCommand(cmd)
                JSONObject().put("ok", res.exitCode == 0).put("output", res.output)
            }
            "swipe" -> {
                val displayId = req.optInt("displayId", -1)
                val x1 = req.optInt("startX", -1)
                val y1 = req.optInt("startY", -1)
                val x2 = req.optInt("endX", -1)
                val y2 = req.optInt("endY", -1)
                val durationMs = req.optInt("durationMs", 280)
                val cmd = runCatching { SecondaryShellCommandPolicy.buildSwipeCommand(displayId, x1, y1, x2, y2, durationMs) }.getOrNull()
                    ?: return JSONObject().put("ok", false).put("error", "invalid_swipe")
                val res = runAllowlistedCommand(cmd)
                JSONObject().put("ok", res.exitCode == 0).put("output", res.output)
            }
            "paste_text" -> {
                val displayId = req.optInt("displayId", -1)
                val text = req.optString("text", "")
                val ok = pasteTextOnDisplay(displayId, text)
                JSONObject().put("ok", ok)
            }
            "move_top_task_to_main" -> {
                val displayId = req.optInt("displayId", -1)
                val reply = moveTopTaskToMainDisplay(displayId)
                if (reply.startsWith("OK:")) {
                    JSONObject().put("ok", true).put("output", reply.removePrefix("OK:"))
                } else {
                    JSONObject().put("ok", false).put("error", reply)
                }
            }
            "grant_permission" -> {
                val kind = req.optString("kind", "")
                val pkg = req.optString("packageName", "")
                val ok = QuickPermissionGrantPolicy.grant(kind, pkg) { cmd ->
                    val result = runAllowlistedCommand(cmd, maxOutputChars = 2000)
                    QuickPermissionCommandResult(result.exitCode, result.output)
                }
                JSONObject().put("ok", ok)
            }
            "shutdown" -> {
                running = false
                Thread {
                    runCatching { Thread.sleep(120) }
                    synchronized(lock) { releaseVirtualDisplayLocked() }
                    exitProcess(0)
                }.start()
                JSONObject().put("ok", true)
            }
            else -> JSONObject().put("ok", false).put("error", "unknown_op:$op")
        }
    }

    private fun createVirtualDisplay(name: String, width: Int, height: Int, densityDpi: Int): Int {
        synchronized(lock) {
            val safeWidth = width.coerceIn(360, 1440)
            val safeHeight = height.coerceIn(480, 2880)
            val safeDpi = densityDpi.coerceIn(160, 560)
            val safeName = name.ifBlank { "VelaVirtualDisplay" }.take(40)

            virtualDisplay?.display?.takeIf { it.isValid }?.let { return it.displayId }
            managedOverlayDisplayId?.let { existingId ->
                val dm = resolveDisplayManager()
                if (dm?.getDisplay(existingId)?.isValid == true) return existingId
                managedOverlayDisplayId = null
            }

            releaseVirtualDisplayLocked()
            reapStaleSiblingDaemonsLocked()

            val dm = resolveDisplayManager()
            if (dm != null) {
                val created = createDirectVirtualDisplayLocked(dm, safeName, safeWidth, safeHeight, safeDpi)
                if (created != null && created > Display.DEFAULT_DISPLAY) {
                    return created
                }
            }
            // Do NOT fall back to persistent global `overlay_display_devices` (Developer Options
            // simulated display), which survives app uninstall and triggers WeChat FLAG_SECURE.
            return -1
        }
    }

    private fun destroyVirtualDisplay(displayId: Int): Boolean {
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
            if (reapStaleSiblingDaemonsLocked()) {
                destroyed = true
            }
            return destroyed
        }
    }

    private fun getActiveVirtualDisplayId(): Int {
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

    private fun pasteTextOnDisplay(displayId: Int, text: String): Boolean {
        if (displayId <= Display.DEFAULT_DISPLAY || text.isEmpty()) return false
        val ctx = shellContext ?: return false
        var clipSet = false
        val latch = CountDownLatch(1)
        val mainLooper = Looper.getMainLooper()
        if (mainLooper != null) {
            Handler(mainLooper).post {
                clipSet = runCatching {
                    val cm = ctx.getSystemService(ClipboardManager::class.java)
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("vela_secondary_input", text))
                        true
                    } else false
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

    private fun moveTopTaskToMainDisplay(sourceDisplayId: Int): String {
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
            "OK:moved_task=$rootTaskId"
        } else {
            "ERR:move_stack(${moveResult.exitCode}):${moveResult.output.take(200)}"
        }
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
            }.getOrNull()
            if (created != null && created.display != null && created.display.isValid) {
                readerThread = thread
                imageReader = reader
                virtualDisplay = created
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
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { readerThread?.quitSafely() }
        readerThread = null
    }

    private fun reapStaleSiblingDaemonsLocked(): Boolean {
        val myPid = Process.myPid()
        var reaped = false
        runCatching {
            File("/proc").listFiles()?.forEach { entry ->
                val pid = entry.name.toIntOrNull() ?: return@forEach
                if (pid == myPid) return@forEach
                val cmdline = runCatching {
                    File(entry, "cmdline").readText().replace('\u0000', ' ').trim()
                }.getOrDefault("")
                if (cmdline.contains("vela_display_daemon") || cmdline.contains("VelaShellDaemonMain") || cmdline.endsWith(":vela_display_shell")) {
                    Process.killProcess(pid)
                    reaped = true
                }
            }
        }
        if (reaped) runCatching { Thread.sleep(180) }
        return reaped
    }

    /**
     * Dead-man's-switch watchdog: if Vela crashes, is swiped away, or is uninstalled — or if
     * a virtual display sits idle for > 90s without an RPC heartbeat — immediately release the
     * VirtualDisplay so no orphan display can ever linger and trigger WeChat screenshot blocking.
     */
    private fun startOrphanDisplayWatchdogThread() {
        Thread({
            while (running) {
                runCatching { Thread.sleep(ORPHAN_WATCHDOG_POLL_MS) }
                if (!running) break
                val hasActiveDisplay = synchronized(lock) {
                    virtualDisplay != null || managedOverlayDisplayId != null
                }
                if (!hasActiveDisplay) continue
                val idleTooLong = (System.currentTimeMillis() - lastActivityAtMs) >= ORPHAN_DISPLAY_IDLE_TIMEOUT_MS
                val hostDead = !isHostAppProcessAlive()
                if (idleTooLong || hostDead) {
                    synchronized(lock) {
                        releaseVirtualDisplayLocked()
                        if (managedOverlayDisplayId != null) {
                            runAllowlistedCommand(SecondaryShellCommandPolicy.buildOverlayDestroyCommand())
                            managedOverlayDisplayId = null
                        }
                    }
                }
            }
        }, "VelaOrphanDisplayWatchdog").apply { isDaemon = true }.start()
    }

    private fun isHostAppProcessAlive(): Boolean {
        return runCatching {
            File("/proc").listFiles()?.any { entry ->
                if (entry.name.toIntOrNull() == null) return@any false
                val cmdline = runCatching {
                    File(entry, "cmdline").readText().replace('\u0000', ' ').trim()
                }.getOrDefault("")
                cmdline == HOST_APP_PACKAGE || cmdline.startsWith("$HOST_APP_PACKAGE:")
            } == true
        }.getOrDefault(true)
    }

    private fun resolveDisplayManager(): DisplayManager? =
        shellContext?.getSystemService(DisplayManager::class.java)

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

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        return MessageDigest.isEqual(a.toByteArray(StandardCharsets.UTF_8), b.toByteArray(StandardCharsets.UTF_8))
    }

    companion object {
        const val DEFAULT_PORT = 38941
        private const val FLAG_PUBLIC = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
        private const val FLAG_OWN_CONTENT_ONLY = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        private const val FLAG_SUPPORTS_TOUCH = 1 shl 6
        private const val FLAG_ROTATES_WITH_CONTENT = 1 shl 7
        private const val FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
        private const val FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS = 1 shl 9
        private const val FLAG_TRUSTED = 1 shl 10
        private const val KEYCODE_PASTE = 279
        private const val HOST_APP_PACKAGE = "com.dallovers.phoneagent"
        private const val ORPHAN_WATCHDOG_POLL_MS = 10_000L
        private const val ORPHAN_DISPLAY_IDLE_TIMEOUT_MS = 90_000L

        @JvmStatic
        fun main(args: Array<String>) {
            val token = args.getOrNull(0).orEmpty().trim()
            val port = args.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1024..65535 } ?: DEFAULT_PORT
            if (token.length < 16) {
                exitProcess(2)
            }
            @Suppress("DEPRECATION")
            Looper.prepareMainLooper()
            val shellCtx = createShellContext()
            val daemon = VelaShellDaemonMain(token, port, shellCtx)
            daemon.startServerThread()
            Looper.loop()
        }

        private fun createShellContext(): Context? {
            return runCatching {
                val atClass = Class.forName("android.app.ActivityThread")
                runCatching { atClass.getMethod("initializeMainlineModules").invoke(null) }
                val at = atClass.getMethod("systemMain").invoke(null)
                val systemCtx = atClass.getMethod("getSystemContext").invoke(at) as Context
                runCatching {
                    systemCtx.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY)
                }.getOrNull() ?: systemCtx
            }.getOrNull()
        }
    }
}
