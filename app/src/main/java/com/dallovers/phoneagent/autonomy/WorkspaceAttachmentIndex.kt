package com.dallovers.phoneagent.autonomy

import android.content.Context
import com.dallovers.phoneagent.DeviceAttachments
import com.dallovers.phoneagent.DocumentReader
import com.dallovers.phoneagent.UserUploadedFilesRegistry
import com.dallovers.phoneagent.WorkspaceFiles
import com.dallovers.phoneagent.WorkspacePaths
import org.json.JSONObject
import java.io.File

/**
 * Real adapter for Member C's courseware matching.
 *
 * Reads ONLY files the owner explicitly uploaded (tracked by UserUploadedFilesRegistry)
 * from the default local workspace, and reuses DocumentReader read-only. Each file is
 * parsed defensively: one bad/encrypted/oversized file must never break proposal creation.
 *
 * This class touches Android APIs, so it is compiled by assembleDebug but exercised
 * on-device; the matching logic itself is covered by pure JVM tests via
 * StaticAttachmentIndex / EmptyAttachmentIndex.
 */
class WorkspaceAttachmentIndex(private val context: Context) : AttachmentIndex {
    override fun list(): List<IndexedAttachment> {
        val filesDir = context.filesDir
        val registry = UserUploadedFilesRegistry(File(filesDir, "vela_user_uploads.json"))
        val names = registry.list(WorkspacePaths.DEFAULT)
        if (names.isEmpty()) return emptyList()

        val root = WorkspacePaths.root(filesDir, WorkspacePaths.DEFAULT)
        val reader = DocumentReader(context, DeviceAttachments(context))
        return names.mapNotNull { name ->
            runCatching {
                val file = File(root, name)
                if (!file.isFile || !file.canRead() || file.length() > WorkspaceFiles.MAX_READ_BYTES) return@runCatching null
                val parsed = reader.read(file, name, JSONObject().put("offset", 0))
                val text = extractText(parsed)
                if (text.isBlank()) null else IndexedAttachment(name = name, textPreview = text.take(MAX_PREVIEW_CHARS))
            }.getOrNull()
        }
    }

    /** DocumentReader puts plain text in "text" (text/Office/image) or per-page "pages[].text" (PDF). */
    private fun extractText(result: JSONObject): String {
        val direct = result.optString("text")
        if (direct.isNotBlank()) return direct
        val pages = result.optJSONArray("pages") ?: return ""
        val builder = StringBuilder()
        for (index in 0 until pages.length()) {
            val page = pages.optJSONObject(index) ?: continue
            builder.append(page.optString("text")).append('\n')
            if (builder.length >= MAX_PREVIEW_CHARS) break
        }
        return builder.toString()
    }

    private companion object {
        const val MAX_PREVIEW_CHARS = 4000
    }
}
