package com.dallovers.phoneagent.proactive

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.dallovers.phoneagent.AgentApplication
import com.dallovers.phoneagent.autonomy.SensitiveAppShield
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.File
import java.time.ZonedDateTime
import kotlin.coroutines.resume

/**
 * Screenshot trigger (Member B trigger #2, v0.5 OCR rework).
 *
 * Watches MediaStore for newly added screenshots, recognises their text locally with ML Kit
 * Chinese OCR and only forwards screenshots whose text hits a clue (截止/报名/作业/课表/会议/链接)
 * to [ProactiveSignalHub].
 *
 * v0.5 fixes:
 * - No more blanket downsample to 1600px: normal screenshots are decoded at full resolution,
 *   tall long-screenshots are decoded as overlapping ~2200px tiles with a BitmapRegionDecoder
 *   so memory stays bounded while every pixel is still read.
 * - ML Kit blocks/lines are re-assembled by coordinates (top first, then left) instead of
 *   relying on the raw, sometimes scrambled `Text.text`.
 * - A screenshot that MediaStore still marks `IS_PENDING = 1` is never skipped: the scan
 *   waits briefly, retries, and leaves `lastId` in front of it so nothing is lost.
 * - Tile stitching / ordering lives in [ScreenshotOcrStitcher] (pure JVM, unit-tested).
 *
 * Old screenshots are never rescanned: the first run records the current highest non-pending
 * `_ID` as a baseline, and the last processed `_ID` is persisted across restarts.
 */
object ScreenshotWatcher {
    private const val STATE_FILE = "vela_proactive_screenshot.json"
    private const val MAX_SCAN_BATCH = 6
    private const val PENDING_RETRY_DELAY_MS = 350L
    private const val MAX_PENDING_RETRIES = 6

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var observer: ContentObserver? = null

    @Volatile
    private var scanning = false

    private val recognizerDelegate = lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }
    private val recognizer by recognizerDelegate

    fun hasPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED) {
                return true
            }
            // Android 14+ "选择部分照片" grants only READ_MEDIA_VISUAL_USER_SELECTED.
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ==
                PackageManager.PERMISSION_GRANTED
        }
        return context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    /** Idempotent: registers the MediaStore observer as soon as read permission is available. */
    fun register(context: Context) {
        val app = context.applicationContext
        if (observer != null || !hasPermission(app)) return
        val target = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                scope.launch { runCatching { scanNow(app) } }
            }
        }
        runCatching {
            app.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, target)
            observer = target
        }
    }

    /**
     * Scans screenshots added since the last processed `_ID`, OCRs them and submits clues.
     * Safe to call from the observer, the patrol worker and tests/diagnostics; concurrent
     * calls are dropped. Returns how many screenshots were OCR-processed.
     */
    suspend fun scanNow(context: Context): Int {
        val app = context.applicationContext as? AgentApplication ?: return 0
        if (!hasPermission(app)) return 0
        synchronized(this) {
            if (scanning) return 0
            scanning = true
        }
        try {
            val stateFile = File(app.filesDir, STATE_FILE)
            val state = loadState(stateFile)
            if (!state.baselined) {
                val baseline = queryMaxScreenshotId(app) ?: 0L
                saveState(stateFile, ScanState(lastId = baseline, baselined = true))
                return 0
            }
            var processed = 0
            var newestId = state.lastId
            var attempt = 0
            while (attempt <= MAX_PENDING_RETRIES) {
                val items = queryNewScreenshots(app, newestId)
                if (items.isEmpty()) break
                var hitPending = false
                for (item in items) {
                    if (item.pending) {
                        // The file is still being written by the system. Keep it (and everything
                        // after it) for the next pass instead of advancing lastId past it.
                        hitPending = true
                        break
                    }
                    newestId = maxOf(newestId, item.id)
                    if (SensitiveAppShield.isProtectedScreenshotFilename(item.displayName)) {
                        // Never decode, OCR, or upload WeChat / financial screenshots.
                        saveState(stateFile, ScanState(lastId = newestId, baselined = true))
                        continue
                    }
                    val visionText = runCatching { recognizeWithDeepSeekVision(app, item.uri) }.getOrNull().orEmpty()
                    val text = visionText.ifBlank { runCatching { recognizeUri(app, item.uri) }.getOrDefault("") }
                    processed++
                    saveState(stateFile, ScanState(lastId = newestId, baselined = true))
                    if (text.isBlank()) continue
                    val clue = ScreenshotTextClassifier.classify(text, ZonedDateTime.now()) ?: continue
                    app.proactiveHub.submit(
                        source = SignalSource.SCREENSHOT,
                        sourceApp = ProactiveSignalPolicy.SCREENSHOT_APP,
                        title = clue.title,
                        content = clue.signalContent(),
                        cooldownScope = "screenshot",
                        cooldownWindowMs = ProactiveSignalPolicy.SCREENSHOT_COOLDOWN_MS,
                        dedupMaterial = clue.dedupKey,
                    )
                }
                if (!hitPending) break
                if (attempt == MAX_PENDING_RETRIES) break
                attempt++
                delay(PENDING_RETRY_DELAY_MS)
            }
            saveState(stateFile, ScanState(lastId = newestId, baselined = true))
            return processed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return 0
        } finally {
            synchronized(this) { scanning = false }
        }
    }

    private data class Shot(val id: Long, val uri: Uri, val pending: Boolean, val displayName: String)

    private data class ScanState(val lastId: Long, val baselined: Boolean)

    private val screenshotFilter =
        "(${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? OR ${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? " +
            "OR ${MediaStore.Images.Media.BUCKET_DISPLAY_NAME} LIKE ? OR ${MediaStore.Images.Media.BUCKET_DISPLAY_NAME} LIKE ?)"
    private val screenshotArgs = arrayOf("%Screenshot%", "%截屏%", "%Screenshot%", "%截屏%")

    private fun queryMaxScreenshotId(context: Context): Long? {
        return runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID),
                "$screenshotFilter AND ${MediaStore.Images.Media.IS_PENDING} = 0",
                screenshotArgs,
                "${MediaStore.Images.Media._ID} DESC",
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else null
            }
        }.getOrNull()
    }

    private fun queryNewScreenshots(context: Context, lastId: Long): List<Shot> {
        val selection = "$screenshotFilter AND ${MediaStore.Images.Media._ID} > ?"
        val args = screenshotArgs + lastId.toString()
        val result = mutableListOf<Shot>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(
                    MediaStore.Images.Media._ID,
                    MediaStore.Images.Media.IS_PENDING,
                    MediaStore.Images.Media.DISPLAY_NAME,
                ),
                selection,
                args,
                "${MediaStore.Images.Media._ID} ASC",
            )?.use { cursor ->
                while (cursor.moveToNext() && result.size < MAX_SCAN_BATCH) {
                    val id = cursor.getLong(0)
                    val pending = cursor.getInt(1) == 1
                    val displayName = cursor.getString(2).orEmpty()
                    result += Shot(
                        id = id,
                        uri = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString()),
                        pending = pending,
                        displayName = displayName,
                    )
                }
            }
        }
        return result
    }

    private data class ImageSize(val width: Int, val height: Int)

    private fun decodeBounds(context: Context, uri: Uri): ImageSize? {
        return runCatching {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            if (options.outWidth <= 0 || options.outHeight <= 0) null
            else ImageSize(options.outWidth, options.outHeight)
        }.getOrNull()
    }

    /** Full-resolution decode: no sampling, so small text in normal screenshots stays readable. */
    private fun decodeFull(context: Context, uri: Uri): Bitmap? {
        return runCatching {
            val options = BitmapFactory.Options().apply {
                inSampleSize = 1
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }.getOrNull()
    }

    /**
     * Prefers DeepSeek / configured multimodal vision directly over local ML Kit OCR so
     * screenshots with posters, tables, schedules or mixed layouts are understood accurately.
     * Falls back silently to local OCR when offline or unconfigured.
     */
    private fun recognizeWithDeepSeekVision(app: AgentApplication, uri: Uri): String? {
        val settings = runCatching { app.controller.loadSettings() }.getOrNull() ?: return null
        if (settings.endpoint.isBlank() || settings.model.isBlank()) return null
        val jpegBytes = encodeScreenshotForVision(app, uri) ?: return null
        val client = com.dallovers.phoneagent.ChatClient(
            imageUrl = { "" },
            dshTokenProvider = { app.deepSeekAccount.tokenOrNull() },
        )
        val prompt = "请直接看懂这张手机截图，用简洁准确的中文提取画面中的核心标题、正文重点、日期、截止时间、地点、金额或取件码；只写图里真实看到的内容，不要编造。"
        return client.describeImageWithVision(settings, jpegBytes, prompt, timeoutMs = 18_000L)
    }

    private fun encodeScreenshotForVision(context: Context, uri: Uri): ByteArray? {
        val bounds = decodeBounds(context, uri) ?: return null
        val maxSide = maxOf(bounds.width, bounds.height).coerceAtLeast(1)
        var sample = 1
        while (maxSide / sample > 1280) sample *= 2
        val bitmap = runCatching {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull() ?: return null
        return try {
            val out = java.io.ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)) return null
            val bytes = out.toByteArray()
            if (bytes.size <= 1_800_000) bytes else null
        } finally {
            bitmap.recycle()
        }
    }

    /** OCRs one screenshot: whole image when normal, overlapping tiles when it is a long screenshot. */
    private suspend fun recognizeUri(context: Context, uri: Uri): String {
        val size = decodeBounds(context, uri) ?: return ""
        if (!ScreenshotOcrStitcher.needsTiling(size.height)) {
            val bitmap = decodeFull(context, uri) ?: return ""
            return try {
                ScreenshotOcrStitcher.composeBlocks(recognizeBlocks(bitmap))
            } finally {
                bitmap.recycle()
            }
        }
        val decoder = runCatching {
            context.contentResolver.openInputStream(uri)?.use { BitmapRegionDecoder.newInstance(it, false) }
        }.getOrNull() ?: return decodeFullFallback(context, uri)
        val tiles = ArrayList<OcrTile>()
        try {
            for (range in ScreenshotOcrStitcher.tileRanges(size.height)) {
                val region = Rect(0, range.first, size.width, range.last + 1)
                val tile = runCatching {
                    decoder.decodeRegion(region, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
                }.getOrNull() ?: continue
                val lines = try {
                    ScreenshotOcrStitcher.composeLines(recognizeBlocks(tile)).map { line ->
                        // Tile-local boxes -> full-screenshot coordinates for seam cutting.
                        line.copy(top = line.top + range.first, bottom = line.bottom + range.first)
                    }
                } finally {
                    tile.recycle()
                }
                tiles += OcrTile(start = range.first, end = range.last + 1, lines = lines)
            }
        } finally {
            runCatching { decoder.recycle() }
        }
        return ScreenshotOcrStitcher.stitchTiles(tiles)
    }

    private suspend fun decodeFullFallback(context: Context, uri: Uri): String {
        val bitmap = runCatching {
            val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }.getOrNull() ?: return ""
        return try {
            ScreenshotOcrStitcher.composeBlocks(recognizeBlocks(bitmap))
        } finally {
            bitmap.recycle()
        }
    }

    /** Runs ML Kit and returns its block/line boxes (bitmap-local coordinates). */
    private suspend fun recognizeBlocks(bitmap: Bitmap): List<OcrBlockBox> {
        val blocks = suspendCancellableCoroutine { continuation ->
            runCatching {
                recognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { result ->
                        if (!continuation.isActive) return@addOnSuccessListener
                        val mapped = result.textBlocks.map { block ->
                            OcrBlockBox(
                                block.lines.mapNotNull { line ->
                                    val box = line.boundingBox ?: return@mapNotNull null
                                    OcrLineBox(line.text, box.top, box.left, box.bottom)
                                },
                            )
                        }
                        continuation.resume(mapped)
                    }
                    .addOnFailureListener { if (continuation.isActive) continuation.resume(emptyList<OcrBlockBox>()) }
            }.onFailure { if (continuation.isActive) continuation.resume(emptyList<OcrBlockBox>()) }
        }
        return blocks
    }

    private fun loadState(file: File): ScanState {
        if (!file.isFile) return ScanState(lastId = 0L, baselined = false)
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            ScanState(
                lastId = root.optLong("lastId", 0L),
                baselined = root.optBoolean("baselined", false),
            )
        }.getOrElse { ScanState(lastId = 0L, baselined = false) }
    }

    private fun saveState(file: File, state: ScanState) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(
                JSONObject().apply {
                    put("schema", 2)
                    put("lastId", state.lastId)
                    put("baselined", state.baselined)
                }.toString(),
                Charsets.UTF_8,
            )
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
