package com.dallovers.phoneagent.proactive

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.dallovers.phoneagent.AgentApplication
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.File
import java.time.ZonedDateTime
import kotlin.coroutines.resume

/**
 * Screenshot trigger (Member B trigger #2).
 *
 * Watches MediaStore for newly added screenshots, OCRs them locally with ML Kit Chinese
 * text recognition, and only forwards screenshots whose text hits a clue (截止/报名/作业/
 * 课表/会议/链接) to [ProactiveSignalHub].
 *
 * Old screenshots are never rescanned: the first run records the current highest `_ID`
 * as a baseline, and the last processed `_ID` is persisted across restarts.
 */
object ScreenshotWatcher {
    private const val STATE_FILE = "vela_proactive_screenshot.json"
    private const val MAX_SCAN_BATCH = 6
    private const val MAX_BITMAP_SIDE = 1600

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
            val items = queryNewScreenshots(app, state.lastId)
            if (items.isEmpty()) return 0
            var processed = 0
            var newestId = state.lastId
            for (item in items) {
                newestId = maxOf(newestId, item.id)
                val bitmap = loadBitmap(app, item.uri) ?: continue
                val text = try {
                    recognize(bitmap)
                } finally {
                    bitmap.recycle()
                }
                processed++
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

    private data class Shot(val id: Long, val uri: Uri)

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
                screenshotFilter,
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
                arrayOf(MediaStore.Images.Media._ID),
                selection,
                args,
                "${MediaStore.Images.Media._ID} ASC",
            )?.use { cursor ->
                while (cursor.moveToNext() && result.size < MAX_SCAN_BATCH) {
                    val id = cursor.getLong(0)
                    result += Shot(id, Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString()))
                }
            }
        }
        return result
    }

    private fun loadBitmap(context: Context, uri: Uri): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_BITMAP_SIDE) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }.getOrNull()
    }

    private suspend fun recognize(bitmap: Bitmap): String = suspendCancellableCoroutine { continuation ->
        runCatching {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { if (continuation.isActive) continuation.resume(it.text) }
                .addOnFailureListener { if (continuation.isActive) continuation.resume("") }
        }.onFailure { if (continuation.isActive) continuation.resume("") }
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
                    put("schema", 1)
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
