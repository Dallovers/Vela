package com.dallovers.phoneagent.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.dallovers.phoneagent.autonomy.MascotSkinManifest
import com.dallovers.phoneagent.autonomy.MascotSkinManifestParser
import com.dallovers.phoneagent.autonomy.SkinKind
import com.dallovers.phoneagent.autonomy.SkinParseResult
import java.io.File
import java.util.zip.ZipInputStream

/**
 * One selectable mascot skin backed by Member C's [MascotSkinManifest] (v8 contract).
 * [manifest] comes straight from [MascotSkinManifestParser]; this wrapper only remembers
 * where the image bytes live (bundled assets, an imported pack folder, or a single file).
 */
data class MascotSkinEntry(
    val id: String,
    val manifest: MascotSkinManifest,
    /** Imported pack folder (grid skins) or the folder holding a single animated file. */
    val directory: File? = null,
    /** Non-null for the built-in asset skin, e.g. `mascot/nailong`. */
    val assetBase: String? = null,
) {
    val name: String get() = manifest.displayName
    val isSingleImage: Boolean get() = manifest.kind == SkinKind.SINGLE_IMAGE

    /** File name of the image relative to its directory / asset base. */
    val imageName: String get() = manifest.assetPath.substringAfterLast('/').substringAfterLast('\\')
}

/**
 * Local mascot skin storage (v0.5, wired to Member C's v8 [MascotSkinManifestParser]).
 *
 * - Built-in default: `assets/mascot/nailong/{pet.json,spritesheet.webp}` parsed through
 *   [MascotSkinManifestParser.parse] with base dir `mascot/nailong` (8×11, 192×208 cells).
 * - Imported skins live in `filesDir/mascot_skins/` only and are never committed to git.
 * - The owner can import a single GIF / WebP / PNG (parsed as a SINGLE_IMAGE manifest) or a
 *   `.zip` containing `pet.json` + its spritesheet (parsed as a SPRITESHEET manifest).
 */
class MascotSkinStore(context: Context) {
    private val appContext = context.applicationContext
    private val rootDir = File(appContext.filesDir, "mascot_skins")
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val parser = MascotSkinManifestParser()

    private val defaultManifest: MascotSkinManifest by lazy {
        runCatching {
            val json = appContext.assets.open("$DEFAULT_ASSET_DIR/pet.json")
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            when (val parsed = parser.parse(json, DEFAULT_ASSET_DIR)) {
                is SkinParseResult.Success -> parsed.manifest
                is SkinParseResult.Invalid -> fallbackManifest()
            }
        }.getOrElse { fallbackManifest() }
    }

    private fun fallbackManifest(): MascotSkinManifest =
        (parser.parse(MascotSkinManifestParserFallbackJson) as? SkinParseResult.Success)?.manifest
            ?: error("default mascot manifest unavailable")

    val defaultSkin: MascotSkinEntry
        get() = MascotSkinEntry(
            id = DEFAULT_SKIN_ID,
            manifest = defaultManifest.copy(assetPath = "$DEFAULT_ASSET_DIR/${defaultManifest.assetPath.substringAfterLast('/')}"),
            directory = null,
            assetBase = DEFAULT_ASSET_DIR,
        )

    /** Default skin first, then imported packs and single images (never in git). */
    fun skins(): List<MascotSkinEntry> = listOf(defaultSkin) + listCustom()

    private fun listCustom(): List<MascotSkinEntry> {
        rootDir.mkdirs()
        val found = ArrayList<MascotSkinEntry>()
        rootDir.listFiles()?.forEach { entry ->
            if (entry.isFile && entry.extension.lowercase() in IMAGE_EXTENSIONS) {
                val parsed = parser.parseAssetPath(entry.name)
                if (parsed is SkinParseResult.Success) {
                    found += MascotSkinEntry(
                        id = "file_${entry.name}",
                        manifest = parsed.manifest.copy(displayName = entry.nameWithoutExtension.take(16).ifBlank { "我的萌宠" }),
                        directory = entry.parentFile,
                        assetBase = null,
                    )
                }
            } else if (entry.isDirectory) {
                val petFile = File(entry, "pet.json")
                if (!petFile.isFile) return@forEach
                val json = runCatching { petFile.readText(Charsets.UTF_8) }.getOrNull() ?: return@forEach
                val parsed = parser.parse(json)
                if (parsed !is SkinParseResult.Success) return@forEach
                val manifest = parsed.manifest
                if (!File(entry, manifest.assetPath.substringAfterLast('/')).isFile) return@forEach
                found += MascotSkinEntry(
                    id = "pack_${entry.name}",
                    manifest = manifest.copy(displayName = manifest.displayName.ifBlank { "自定义萌宠" }),
                    directory = entry,
                    assetBase = null,
                )
            }
        }
        return found.sortedBy { it.id }
    }

    fun currentSkin(): MascotSkinEntry {
        val selected = prefs.getString(KEY_SELECTED, null)
        return skins().firstOrNull { it.id == selected } ?: defaultSkin
    }

    fun select(skin: MascotSkinEntry) {
        prefs.edit().putString(KEY_SELECTED, skin.id).apply()
    }

    /** Imports one GIF / WebP / PNG file from a document [uri] and selects it. */
    fun importImage(uri: Uri): Result<MascotSkinEntry> = runCatching {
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
            input.use { source -> target.outputStream().use { out -> source.copyTo(out, 64 * 1024) } }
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
        val parsed = parser.parseAssetPath(target.name)
        if (parsed !is SkinParseResult.Success) {
            target.delete()
            error("这个动图我认不出来，换一个试试")
        }
        val name = display.substringBeforeLast('.').trim().take(16).ifBlank { "我的萌宠" }
        val skin = MascotSkinEntry(
            id = "file_${target.name}",
            manifest = parsed.manifest.copy(displayName = name),
            directory = rootDir,
            assetBase = null,
        )
        select(skin)
        skin
    }

    /**
     * Imports a `.zip` pack containing `pet.json` + its spritesheet (any folder layout),
     * validates it through [MascotSkinManifestParser], stores it under
     * `filesDir/mascot_skins/pack_<time>/` and selects it.
     */
    fun importPack(zipUri: Uri): Result<MascotSkinEntry> = runCatching {
        val resolver = appContext.contentResolver
        val input = resolver.openInputStream(zipUri) ?: error("打不开这个压缩包")
        var petJson: String? = null
        val imageEntries = linkedMapOf<String, ByteArray>()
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
                    name.endsWith(".webp", true) || name.endsWith(".png", true) || name.endsWith(".gif", true) ->
                        imageEntries.putIfAbsent(name, bytes)
                }
            }
        }
        val rawJson = petJson ?: error("压缩包里没有找到 pet.json")
        val parsed = parser.parse(rawJson)
        if (parsed !is SkinParseResult.Success) {
            val reason = (parsed as SkinParseResult.Invalid).reason
            error(reason)
        }
        val manifest = parsed.manifest
        val wantedName = manifest.assetPath.substringAfterLast('/').substringAfterLast('\\')
        val sheetBytes = imageEntries[wantedName]
            ?: imageEntries.entries.firstOrNull { it.key.endsWith(".webp", ignoreCase = true) }?.value
            ?: error("压缩包里没有找到精灵图 spritesheet.webp")
        rootDir.mkdirs()
        val dir = File(rootDir, "pack_${System.currentTimeMillis()}")
        if (!dir.mkdirs()) error("存不下了，清理一下手机空间再试")
        try {
            File(dir, "pet.json").writeText(rawJson, Charsets.UTF_8)
            val imageFile = File(dir, wantedName.ifBlank { "spritesheet.webp" })
            imageFile.writeBytes(sheetBytes)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(imageFile.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("精灵图打不开，换个文件试试")
            val skin = MascotSkinEntry(
                id = "pack_${dir.name}",
                manifest = manifest,
                directory = dir,
                assetBase = null,
            )
            select(skin)
            skin
        } catch (error: Throwable) {
            dir.deleteRecursively()
            throw error
        }
    }

    /** Deletes an imported skin; the built-in default cannot be deleted. */
    fun deleteSkin(skin: MascotSkinEntry): Boolean {
        if (skin.id == DEFAULT_SKIN_ID) return false
        val removed = when {
            skin.id.startsWith("pack_") && skin.directory != null -> skin.directory.deleteRecursively()
            skin.id.startsWith("file_") && skin.directory != null -> File(skin.directory, skin.imageName).delete()
            else -> false
        }
        if (removed && prefs.getString(KEY_SELECTED, null) == skin.id) {
            prefs.edit().remove(KEY_SELECTED).apply()
        }
        return removed
    }

    /** Decodes a grid spritesheet (bundled asset or imported pack). */
    fun loadBitmap(skin: MascotSkinEntry): Bitmap? = runCatching {
        val stream = if (skin.assetBase != null) {
            appContext.assets.open("${skin.assetBase}/${skin.imageName}")
        } else {
            File(skin.directory, skin.imageName).inputStream()
        }
        stream.use { BitmapFactory.decodeStream(it) }
    }.getOrNull()

    /** The imported single-image file (GIF / WebP) for ImageDecoder playback, if any. */
    fun animatedFile(skin: MascotSkinEntry): File? {
        if (!skin.isSingleImage || skin.assetBase != null) return null
        return File(skin.directory, skin.imageName)
    }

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
        private val IMAGE_EXTENSIONS = setOf("gif", "webp", "png")

        /** Safe fallback if the bundled pet.json cannot be read. */
        private const val MascotSkinManifestParserFallbackJson =
            """{"id":"nailong","displayName":"奶龙","spriteVersionNumber":2,"spritesheetPath":"spritesheet.webp"}"""
    }
}
