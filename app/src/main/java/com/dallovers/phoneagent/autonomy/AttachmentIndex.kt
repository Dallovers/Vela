package com.dallovers.phoneagent.autonomy

/**
 * Read-only attachment abstraction. Member C's real adapter will feed this from
 * UserUploadedFilesRegistry + WorkspaceFiles + DocumentReader; keeping it pure
 * JVM makes the matching logic unit-testable without Android.
 */
data class IndexedAttachment(
    val name: String,
    val textPreview: String = "",
)

interface AttachmentIndex {
    fun list(): List<IndexedAttachment>
}

class StaticAttachmentIndex(
    private val documents: List<IndexedAttachment>,
) : AttachmentIndex {
    override fun list(): List<IndexedAttachment> = documents
}

/** Empty index used when the file library has no uploaded documents. */
object EmptyAttachmentIndex : AttachmentIndex {
    override fun list(): List<IndexedAttachment> = emptyList()
}
