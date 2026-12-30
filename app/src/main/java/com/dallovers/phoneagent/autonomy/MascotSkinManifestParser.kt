package com.dallovers.phoneagent.autonomy

import org.json.JSONObject
import java.util.Locale

/** Five semantic states consumed by the desktop pet renderer. */
enum class MascotState {
    IDLE, THINKING, WORKING, HAPPY, SLEEPING,
}

private val MASCOT_DEFAULT_STATES = mapOf(
    MascotState.IDLE to StateAction(0, 8, 8, true),
    // nailong row 6 "waiting" = 托腮思考
    MascotState.THINKING to StateAction(6, 8, 8, true),
    // nailong row 7 "running" = 西装敲代码
    MascotState.WORKING to StateAction(7, 8, 10, true),
    // nailong row 3 "waving" = 捂肚爆笑
    MascotState.HAPPY to StateAction(3, 8, 8, true),
    // No dedicated sleeping row in the 8x11 sheet: safely fall back to idle.
    MascotState.SLEEPING to StateAction(0, 8, 6, true),
)

enum class SkinKind { SINGLE_IMAGE, SPRITESHEET }

data class FrameRect(val row: Int, val column: Int, val frameIndex: Int)

data class StateAction(
    val row: Int,
    val frameCount: Int,
    val fps: Int = 8,
    val loop: Boolean = true,
) {
    fun frameAt(tick: Int): FrameRect {
        val safeTick = tick.coerceAtLeast(0)
        val col = safeTick % frameCount.coerceAtLeast(1)
        return FrameRect(row, col, col)
    }
}

/**
 * Safe, clamped description handed to Member B's renderer.
 * Cell rectangles are always inside the declared grid — never negative or out of bounds.
 */
data class MascotSkinManifest(
    val id: String,
    val displayName: String,
    val kind: SkinKind,
    val assetPath: String,
    val columns: Int,
    val rows: Int,
    val cellWidth: Int = DEFAULT_CELL_WIDTH,
    val cellHeight: Int = DEFAULT_CELL_HEIGHT,
    val states: Map<MascotState, StateAction>,
    val fallbackState: MascotState = MascotState.IDLE,
    val version: Int = 2,
) {
    fun actionFor(state: MascotState?): StateAction =
        states[state ?: fallbackState] ?: states[fallbackState] ?: MASCOT_DEFAULT_STATES.getValue(MascotState.IDLE)

    fun frameFor(state: MascotState?, tick: Int): FrameRect =
        actionFor(state).frameAt(tick)

    /** intArrayOf(left, top, width, height), safe for direct Image cropping. */
    fun cellRectFor(state: MascotState?, tick: Int): IntArray {
        val frame = frameFor(state, tick)
        return intArrayOf(
            frame.column * cellWidth,
            frame.row * cellHeight,
            cellWidth,
            cellHeight,
        )
    }

    companion object {
        const val DEFAULT_CELL_WIDTH = 192
        const val DEFAULT_CELL_HEIGHT = 208
    }
}

sealed class SkinParseResult {
    data class Success(val manifest: MascotSkinManifest) : SkinParseResult()
    data class Invalid(val reason: String) : SkinParseResult()
}

/**
 * Pure-JVM skin manifest parser.
 *
 * Default standard is the nailong-codex-pet package (pet.json + spritesheet.webp,
 * 8 x 11 grid, 192 x 208 cells). Missing grid or state fields are filled with
 * nailong defaults so the bundled pet.json parses with zero errors; malformed
 * JSON and out-of-range frame numbers degrade safely instead of crashing.
 */
class MascotSkinManifestParser {
    fun parse(manifestJson: String, assetBaseDir: String = ""): SkinParseResult {
        if (manifestJson.isBlank()) return SkinParseResult.Invalid("桌宠配置是空的，先按默认桌宠显示")
        val trimmed = manifestJson.trim()
        if (SINGLE_IMAGE_EXTENSIONS.any { trimmed.lowercase(Locale.getDefault()).endsWith(it) }) {
            return SkinParseResult.Success(singleImageManifest(trimmed, assetBaseDir))
        }
        val root = runCatching { JSONObject(trimmed) }.getOrNull()
            ?: return SkinParseResult.Invalid("桌宠配置看不懂，先按默认桌宠显示")
        if (listOf("states", "actions", "grid").any { root.has(it) && root.optJSONObject(it) == null }) {
            return SkinParseResult.Invalid("桌宠配置格式不对，先按默认桌宠显示")
        }

        val pathRaw = listOf("spritesheetPath", "assetPath", "imagePath", "gifPath")
            .mapNotNull { root.optString(it).takeIf { v -> v.isNotBlank() } }
            .firstOrNull().orEmpty()
        val assetPath = joinAssetPath(assetBaseDir, pathRaw.ifBlank { DEFAULT_SHEET })
        val grid = root.optJSONObject("grid")
        val hasExplicitGrid = grid != null ||
            root.has("columns") || root.has("rows") ||
            root.has("states") || root.has("actions")
        val isSingleImage = !hasExplicitGrid &&
            SINGLE_IMAGE_EXTENSIONS.any { assetPath.lowercase(Locale.getDefault()).endsWith(it) } &&
            !assetPath.lowercase(Locale.getDefault()).endsWith("spritesheet.webp")
        if (isSingleImage) return SkinParseResult.Success(
            singleImageManifest(
                assetPath = assetPath,
                baseDir = "",
                id = root.optString("id", "custom_gif").take(40).ifBlank { "custom_gif" },
                displayName = root.optString("displayName", "我的桌宠").take(40).ifBlank { "我的桌宠" },
            ),
        )

        val columns = clampInt(
            grid?.optInt("columns", root.optInt("columns", DEFAULT_COLUMNS)) ?: root.optInt("columns", DEFAULT_COLUMNS),
            DEFAULT_COLUMNS, 1, 64,
        )
        val rows = clampInt(
            grid?.optInt("rows", root.optInt("rows", DEFAULT_ROWS)) ?: root.optInt("rows", DEFAULT_ROWS),
            DEFAULT_ROWS, 1, 64,
        )
        val cellWidth = clampInt(
            grid?.optInt("cellWidth", root.optInt("cellWidth", MascotSkinManifest.DEFAULT_CELL_WIDTH))
                ?: root.optInt("cellWidth", MascotSkinManifest.DEFAULT_CELL_WIDTH),
            MascotSkinManifest.DEFAULT_CELL_WIDTH, 16, 1024,
        )
        val cellHeight = clampInt(
            grid?.optInt("cellHeight", root.optInt("cellHeight", MascotSkinManifest.DEFAULT_CELL_HEIGHT))
                ?: root.optInt("cellHeight", MascotSkinManifest.DEFAULT_CELL_HEIGHT),
            MascotSkinManifest.DEFAULT_CELL_HEIGHT, 16, 1024,
        )
        val statesObj = root.optJSONObject("states") ?: root.optJSONObject("actions")
        val states = MascotState.entries.associateWith { state ->
            val default = MASCOT_DEFAULT_STATES.getValue(state)
            parseState(statesObj?.opt(state.name.lowercase(Locale.getDefault())), default, columns, rows)
                ?: parseAliasedState(statesObj, state, default, columns, rows)
        }
        val version = clampInt(root.optInt("spriteVersionNumber", root.optInt("version", 2)), 2, 1, 99)
        return SkinParseResult.Success(
            MascotSkinManifest(
                id = root.optString("id", "nailong").take(40).ifBlank { "nailong" },
                displayName = root.optString("displayName", "奶龙").take(40).ifBlank { "奶龙" },
                kind = SkinKind.SPRITESHEET,
                assetPath = assetPath,
                columns = columns,
                rows = rows,
                cellWidth = cellWidth,
                cellHeight = cellHeight,
                states = states,
                fallbackState = MascotState.IDLE,
                version = version,
            ),
        )
    }

    /** Convenience entry for a single animated GIF/WebP path. */
    fun parseAssetPath(assetPath: String): SkinParseResult = parse(assetPath.trim())

    private fun parseState(
        raw: Any?,
        default: StateAction,
        columns: Int,
        rows: Int,
    ): StateAction? {
        if (raw == null) return null
        if (raw is Number) {
            val row = clampInt(raw.toInt(), default.row, 0, rows - 1)
            return StateAction(row, columns.coerceAtMost(default.frameCount), default.fps, default.loop)
        }
        val obj = runCatching { JSONObject(raw.toString()) }.getOrNull() ?: return null
        val row = clampInt(obj.optInt("row", default.row), default.row, 0, rows - 1)
        val frameCount = clampInt(
            obj.optInt("frameCount", obj.optInt("frames", columns.coerceAtMost(default.frameCount))),
            columns.coerceAtMost(default.frameCount), 1, columns,
        )
        val fps = clampInt(obj.optInt("fps", default.fps), default.fps, 1, 60)
        val loop = if (obj.has("loop")) obj.optBoolean("loop", default.loop) else default.loop
        return StateAction(row, frameCount, fps, loop)
    }

    /** Also understands the nailong animation-triggers.json state names. */
    private fun parseAliasedState(
        obj: JSONObject?,
        state: MascotState,
        default: StateAction,
        columns: Int,
        rows: Int,
    ): StateAction {
        val aliases = when (state) {
            MascotState.IDLE -> listOf("idle")
            MascotState.THINKING -> listOf("waiting", "thinking")
            MascotState.WORKING -> listOf("running", "review", "working")
            MascotState.HAPPY -> listOf("waving", "jumping", "happy")
            MascotState.SLEEPING -> listOf("sleeping", "failed")
        }
        aliases.forEach { alias ->
            parseState(obj?.opt(alias), default, columns, rows)?.let { return it }
        }
        return default.copy(row = default.row.coerceIn(0, rows - 1), frameCount = default.frameCount.coerceIn(1, columns))
    }

    private fun singleImageManifest(
        assetPath: String,
        baseDir: String,
        id: String = "custom_gif",
        displayName: String = "我的桌宠",
    ): MascotSkinManifest {
        val path = joinAssetPath(baseDir, assetPath).ifBlank { "pet.gif" }
        val idle = StateAction(0, 1, 8, true)
        return MascotSkinManifest(
            id = id,
            displayName = displayName,
            kind = SkinKind.SINGLE_IMAGE,
            assetPath = path,
            columns = 1,
            rows = 1,
            states = MascotState.entries.associateWith { idle },
            fallbackState = MascotState.IDLE,
            version = 1,
        )
    }

    private fun joinAssetPath(baseDir: String, path: String): String {
        if (baseDir.isBlank()) return path
        val cleanBase = baseDir.trimEnd('/')
        return if (path.startsWith("/") || path.contains("://")) path else "$cleanBase/$path"
    }

    private fun clampInt(value: Int, fallback: Int, min: Int, max: Int): Int =
        if (value in min..max) value else fallback.coerceIn(min, max)

    private companion object {
        const val DEFAULT_COLUMNS = 8
        const val DEFAULT_ROWS = 11
        const val DEFAULT_SHEET = "spritesheet.webp"
        val SINGLE_IMAGE_EXTENSIONS = listOf(".gif", ".webp", ".png")
    }
}
