import java.io.File

/**
 * Loads documents from a directory.
 * Supports .md and .txt files.
 */
object DocumentLoader {

    data class Document(
        val source: String,    // filename
        val content: String,   // full text
        val type: DocumentType
    )

    enum class DocumentType { MARKDOWN, TEXT }

    private val SUPPORTED_EXTENSIONS = mapOf(
        "md" to DocumentType.MARKDOWN,
        "txt" to DocumentType.TEXT
    )

    /**
     * Load all supported documents from a directory.
     * Non-recursive by default; set recursive=true to include subdirectories.
     */
    fun loadFromDirectory(path: String, recursive: Boolean = false): List<Document> {
        val dir = File(path)
        if (!dir.exists() || !dir.isDirectory) {
            throw IllegalArgumentException("Directory not found: $path")
        }

        val files = if (recursive) dir.walkTopDown().toList() else dir.listFiles()?.toList() ?: emptyList()

        return files
            .filter { it.isFile }
            .mapNotNull { file ->
                val ext = file.extension.lowercase()
                val type = SUPPORTED_EXTENSIONS[ext] ?: return@mapNotNull null
                val content = file.readText(Charsets.UTF_8).trim()
                if (content.isEmpty()) return@mapNotNull null

                Document(
                    source = file.name,
                    content = content,
                    type = type
                )
            }
            .also { println("[Loader] Loaded ${it.size} documents from $path") }
    }

    /** Get basic stats about loaded documents */
    fun stats(documents: List<Document>): String = buildString {
        appendLine("Documents: ${documents.size}")
        documents.forEach { doc ->
            val chars = doc.content.length
            val lines = doc.content.lines().size
            val pages = (chars / 2000.0) // rough estimate: ~2000 chars per page
            appendLine("  ${doc.source}: ${lines} lines, ${chars} chars (~${"%.1f".format(pages)} pages)")
        }
        val totalChars = documents.sumOf { it.content.length }
        appendLine("Total: ${totalChars} chars (~${"%.1f".format(totalChars / 2000.0)} pages)")
    }
}
