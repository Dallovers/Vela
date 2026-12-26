package com.dallovers.phoneagent.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

/** One sprite-sheet action: which row it lives on, how many frames it uses and its playback speed. */
data class MascotAction(
    val row: Int,
    val frames: Int,
    val fps: Float = 8f,
)

/**
 * Pet definition read from `pet.json`.
 *
 * The built-in nailong pack (assets/mascot/nailong) only ships `id / displayName /
 * spritesheetPath / spriteVersionNumber`, so missing fields fall back to the standard
 * Codex v2 layout: 8 columns × 11 rows, rows 0-8 = the nine standard actions, rows 9-10
 * reserved (used as static "rest"). Custom packs may override `columns`, `rows` and
 * `actions` (object map or array of `{name,row,frames,fps}`).
 */
data class MascotPetSpec(
    val id: String = "nailong",
    val displayName: String = "奶龙",
    val columns: Int = DEFAULT_COLUMNS,
    val rows: Int = DEFAULT_ROWS,
    val actions: Map<String, MascotAction> = defaultActions(),
    val spriteFile: String = "spritesheet.webp",
) {
    fun action(name: String): MascotAction =
        actions[name] ?: actions["idle"] ?: MascotAction(0, columns.coerceAtLeast(1), 6f)

    companion object {
        const val DEFAULT_COLUMNS = 8
        const val DEFAULT_ROWS = 11

        /** Row map of the nailong pack (see README of Tomorins/nailong-codex-pet). */
        fun defaultActions(columns: Int = DEFAULT_COLUMNS, rows: Int = DEFAULT_ROWS): Map<String, MascotAction> {
            val map = linkedMapOf(
                "idle" to MascotAction(0, columns, 6f),
                "walkRight" to MascotAction(1, columns, 10f),
                "walkLeft" to MascotAction(2, columns, 10f),
                "laugh" to MascotAction(3, columns, 10f),
                "happy" to MascotAction(4, columns, 10f),
                "sad" to MascotAction(5, columns, 7f),
                "thinking" to MascotAction(6, columns, 8f),
                "working" to MascotAction(7, columns, 10f),
                "review" to MascotAction(8, columns, 10f),
                "rest" to MascotAction(9, columns, 0f),
            )
            return map.filterValues { it.row in 0 until rows }
        }
    }
}

object PetSpecParser {
    private const val MAX_COLUMNS = 32
    private const val MAX_ROWS = 64

    /** Parses `pet.json`; returns null when the text is not a JSON object at all. */
    fun parse(json: String): MascotPetSpec? = runCatching {
        val root = JSONObject(json)
        val columns = root.optInt("columns", MascotPetSpec.DEFAULT_COLUMNS)
            .takeIf { it in 1..MAX_COLUMNS } ?: MascotPetSpec.DEFAULT_COLUMNS
        val rows = root.optInt("rows", MascotPetSpec.DEFAULT_ROWS)
            .takeIf { it in 1..MAX_ROWS } ?: MascotPetSpec.DEFAULT_ROWS
        val spriteFile = root.optString("spritesheetPath").trim()
            .substringAfterLast('/').substringAfterLast('\\')
            .takeIf { it.isNotBlank() && it.length <= 80 } ?: "spritesheet.webp"
        val id = root.optString("id").trim().take(32).ifBlank { "custom" }
        val name = root.optString("displayName").trim().take(20).ifBlank { id }
        val actions = linkedMapOf<String, MascotAction>()
        root.optJSONObject("actions")?.let { obj ->
            for (key in obj.keys()) {
                obj.optJSONObject(key)?.let { readAction(it, columns, rows) }?.let { actions[key] = it }
            }
        }
        root.optJSONArray("actions")?.let { array: JSONArray ->
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val key = item.optString("name").trim()
                if (key.isEmpty()) continue
                readAction(item, columns, rows)?.let { actions[key] = it }
            }
        }
        MascotPetSpec(
            id = id,
            displayName = name,
            columns = columns,
            rows = rows,
            actions = actions.ifEmpty { MascotPetSpec.defaultActions(columns, rows) },
            spriteFile = spriteFile,
        )
    }.getOrNull()

    private fun readAction(obj: JSONObject, columns: Int, rows: Int): MascotAction? {
        val row = obj.optInt("row", -1)
        if (row !in 0 until rows) return null
        val frames = obj.optInt("frames", columns).coerceIn(1, columns)
        val fps = obj.optDouble("fps", 8.0).toFloat().coerceIn(0f, 30f)
        return MascotAction(row, frames, fps)
    }
}

/** A selectable mascot look: either a sprite grid (`pet.json` + sheet) or one animated image. */
sealed interface MascotSkin {
    val id: String
    val name: String

    /** Grid sheet: default assets under [assetDir] or an imported pack in [directory]. */
    data class SpriteGrid(
        override val id: String,
        override val name: String,
        val spec: MascotPetSpec,
        val directory: File?,
        val assetDir: String?,
    ) : MascotSkin

    /** Single GIF / WebP (possibly animated) file imported by the owner. */
    data class AnimatedFile(
        override val id: String,
        override val name: String,
        val file: File,
    ) : MascotSkin
}

/**
 * Local mascot skin storage (v0.5).
 *
 * - Built-in default: `assets/mascot/nailong/{pet.json,spritesheet.webp}` (nailong, 8×11).
 * - Imported skins live in `filesDir/mascot_skins/` only — never written back to git/assets.
 * - The owner can import a single GIF / WebP / PNG, or a `.zip` containing
 *   `pet.json` + its spritesheet (a different `pet.json + spritesheet.webp` pack).
 */
class MascotSkinStore(context: Context) {
    private val appContext = context.applicationContext
    private val rootDir = File(appContext.filesDir, "mascot_skins")
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val defaultSpec: MascotPetSpec by lazy {
        runCatching {
            appContext.assets.open("$DEFAULT_ASSET_DIR/pet.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
                .let(PetSpecParser::parse)
        }.getOrNull() ?: MascotPetSpec()
    }

    val defaultSkin: MascotSkin.SpriteGrid
        get() = MascotSkin.SpriteGrid(
            id = DEFAULT_SKIN_ID,
            name = defaultSpec.displayName.ifBlank { "奶龙" },
            spec = defaultSpec,
            directory = null,
            assetDir = DEFAULT_ASSET_DIR,
        )

    /** Default skin first, then imported packs and animated files (none of the custom ones are in git). */
    fun skins(): List<MascotSkin> = listOf(defaultSkin) + listCustom()

    private fun listCustom(): List<MascotSkin> {
        rootDir.mkdirs()
        val found = ArrayList<MascotSkin>()
        rootDir.listFiles()?.forEach { entry ->
            if (entry.isFile && entry.extension.lowercase() in ANIMATED_EXTENSIONS) {
                found += MascotSkin.AnimatedFile(
                    id = "file_${entry.name}",
                    name = entry.nameWithoutExtension.take(16).ifBlank { "我的萌宠" },
                    file = entry,
                )
            } else if (entry.isDirectory) {
                val petFile = File(entry, "pet.json")
                if (!petFile.isFile) return@forEach
                val spec = runCatching { PetSpecParser.parse(petFile.readText(Charsets.UTF_8)) }.getOrNull() ?: return@forEach
                val sheet = File(entry, spec.spriteFile)
                if (!sheet.isFile || sheet.length() <= 0L) return@forEach
                found += MascotSkin.SpriteGrid(
                    id = "pack_${entry.name}",
                    name = spec.displayName.take(16).ifBlank { "自定义萌宠" },
                    spec = spec,
                    directory = entry,
                    assetDir = null,
                )
            }
        }
        return found.sortedBy { it.id }
    }

    fun currentSkin(): MascotSkin {
        val selected = prefs.getString(KEY_SELECTED, null)
        return skins().firstOrNull { it.id == selected } ?: defaultSkin
    }

    fun select(skin: MascotSkin) {
        prefs.edit().putString(KEY_SELECTED, skin.id).apply()
    }

    /** Imports one GIF / WebP / PNG file from a document [uri] and selects it. */
    fun importImage(uri: Uri): Result<MascotSkin> = runCatching {
        val resolver = appContext.contentResolver
        val mime = resolver.getType(uri).orEmpty().lowercase()
        val display = displayName(uri).orEmpty()
        val ext = when {
            mime.contains("gif") || display.endsWith(".gif", ignoreCase = true) -> "gif"
            mime.contains("webp") || display.endsWith(".webp", ignoreCase = true) -> "webp"
            mime.contains("png") || display.endsWith(".png", ignoreCase = true) -> "png"
            else -> error("这个文件不是动图，请选 GIF 或 WebP 图片")
        }
        rootDir.mkdirs()
        val target = File(rootDir, "mine_${System.currentTimeMillis()}.$ext")
        val input = resolver.openInputStream(uri) ?: error("打不开这个文件，换一个试试")
        try {
            input.use { source ->
                target.outputStream().use { out -> source.copyTo(out, 64 * 1024) }
            }
        } catch (error: Throwable) {
            target.delete()
            throw error
        }
        if (target.length() <= 0L) {
            target.delete()
            error("这个文件是空的")
        }
        if (target.length() > MAX_FILE_BYTES) {
            target.delete()
            error("这个文件太大了，换小一点的动图")
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(target.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            target.delete()
            error("这个图片打不开，换一张试试")
        }
        val name = display.substringBeforeLast('.').trim().take(16).ifBlank { "我的萌宠" }
        val skin = MascotSkin.AnimatedFile(id = "file_${target.name}", name = name, file = target)
        select(skin)
        skin
    }

    /**
     * Imports a `.zip` pack containing `pet.json` + its spritesheet (any folder layout),
     * validates it, stores it under `filesDir/mascot_skins/pack_<time>/` and selects it.
     */
    fun importPack(zipUri: Uri): Result<MascotSkin.SpriteGrid> = runCatching {
        val resolver = appContext.contentResolver
        val input = resolver.openInputStream(zipUri) ?: error("打不开这个压缩包")
        var petJson: String? = null
        val spriteEntries = linkedMapOf<String, ByteArray>()
        var total = 0L
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name.substringAfterLast('/').substringAfterLast('\\')
                if (name.isBlank()) continue
                val bytes = zip.readLimited(MAX_FILE_BYTES)
                total += bytes.size
                if (total > MAX_PACK_BYTES) error("压缩包太大了，换一个小一点的")
                when {
                    name.equals("pet.json", ignoreCase = true) && petJson == null -> petJson = String(bytes, Charsets.UTF_8)
                    name.endsWith(".webp", ignoreCase = true) || name.endsWith(".png", ignoreCase = true) ->
                        spriteEntries.putIfAbsent(name, bytes)
                }
            }
        }
        val spec = petJson?.let(PetSpecParser::parse) ?: error("压缩包里没有找到 pet.json")
        val sheetBytes = spriteEntries[spec.spriteFile]
            ?: spriteEntries.entries.firstOrNull { it.key.endsWith(".webp", true) }?.value
            ?: error("压缩包里没有找到精灵图 spritesheet.webp")
        rootDir.mkdirs()
        val dir = File(rootDir, "pack_${System.currentTimeMillis()}")
        if (!dir.mkdirs()) error("存不下了，清理一下手机空间再试")
        try {
            File(dir, "pet.json").writeText(petJson, Charsets.UTF_8)
            File(dir, spec.spriteFile).writeBytes(sheetBytes)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(File(dir, spec.spriteFile).path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("精灵图打不开，换个文件试试")
            val skin = MascotSkin.SpriteGrid(
                id = "pack_${dir.name}",
                name = spec.displayName.take(16).ifBlank { "自定义萌宠" },
                spec = spec,
                directory = dir,
                assetDir = null,
            )
            select(skin)
            skin
        } catch (error: Throwable) {
            dir.deleteRecursively()
            throw error
        }
    }

    /** Deletes an imported skin; the built-in default cannot be deleted. */
    fun deleteSkin(skin: MascotSkin): Boolean {
        val removed = when (skin) {
            is MascotSkin.AnimatedFile -> skin.id.startsWith("file_") && skin.file.delete()
            is MascotSkin.SpriteGrid -> skin.directory != null && skin.directory.deleteRecursively()
        }
        if (removed && prefs.getString(KEY_SELECTED, null) == skin.id) {
            prefs.edit().remove(KEY_SELECTED).apply()
        }
        return removed
    }

    /** Decodes the spritesheet of a grid skin (kept on the heap by the overlay while visible). */
    fun loadBitmap(skin: MascotSkin.SpriteGrid): Bitmap? = runCatching {
        val stream = if (skin.assetDir != null) {
            appContext.assets.open("${skin.assetDir}/${skin.spec.spriteFile}")
        } else {
            File(skin.directory, skin.spec.spriteFile).inputStream()
        }
        stream.use { BitmapFactory.decodeStream(it) }
    }.getOrNull()

    private fun displayName(uri: Uri): String? = runCatching {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun ZipInputStream.readLimited(limit: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var read = 0L
        while (true) {
            val count = read(buffer)
            if (count <= 0) break
            read += count
            if (read > limit) error("压缩包里的单个文件太大了")
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    companion object {
        const val DEFAULT_ASSET_DIR = "mascot/nailong"
        const val DEFAULT_SKIN_ID = "default_nailong"
        private const val PREFS_NAME = "vela_mascot_skin"
        private const val KEY_SELECTED = "selected_skin"
        private const val MAX_FILE_BYTES = 12L * 1024 * 1024
        private const val MAX_PACK_BYTES = 24L * 1024 * 1024
        private val ANIMATED_EXTENSIONS = setOf("gif", "webp", "png")
    }
}
