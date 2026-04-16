/**
 * A chunk of text with metadata.
 */
data class DocumentChunk(
    val chunkId: String,
    val source: String,     // filename
    val title: String,      // section title or "Part N"
    val section: String,    // full section path, e.g. "Installation > Requirements"
    val text: String,       // chunk content
    val strategy: String,   // "fixed" or "structure"
    val charOffset: Int = 0 // position in original document
)

/**
 * Strategy 1: Fixed-size chunking.
 * Splits text into chunks of roughly equal size with optional overlap.
 * Splits on sentence/paragraph boundaries when possible.
 */
object FixedSizeChunker {

    fun chunk(
        doc: DocumentLoader.Document,
        chunkSize: Int = 800,
        overlap: Int = 150
    ): List<DocumentChunk> {
        val text = doc.content
        if (text.length <= chunkSize) {
            return listOf(
                DocumentChunk(
                    chunkId = "${doc.source}:fixed:0",
                    source = doc.source,
                    title = "Part 1",
                    section = doc.source,
                    text = text,
                    strategy = "fixed",
                    charOffset = 0
                )
            )
        }

        val chunks = mutableListOf<DocumentChunk>()
        var start = 0
        var partNum = 1

        while (start < text.length) {
            var end = (start + chunkSize).coerceAtMost(text.length)

            // Try to break at a paragraph or sentence boundary
            if (end < text.length) {
                val searchFrom = start + (chunkSize * 0.6).toInt()
                val paragraphBreak = text.lastIndexOf("\n\n", end)
                val sentenceBreak = text.lastIndexOf(". ", end)
                val lineBreak = text.lastIndexOf("\n", end)

                end = when {
                    paragraphBreak > searchFrom -> paragraphBreak + 2
                    sentenceBreak > searchFrom -> sentenceBreak + 2
                    lineBreak > searchFrom -> lineBreak + 1
                    else -> end
                }
            }

            val chunkText = text.substring(start, end).trim()
            if (chunkText.isNotEmpty()) {
                chunks.add(
                    DocumentChunk(
                        chunkId = "${doc.source}:fixed:${partNum - 1}",
                        source = doc.source,
                        title = "Part $partNum",
                        section = doc.source,
                        text = chunkText,
                        strategy = "fixed",
                        charOffset = start
                    )
                )
                partNum++
            }

            start = (end - overlap).coerceAtLeast(start + 1)
            if (end >= text.length) break
        }

        return chunks
    }
}

/**
 * Strategy 2: Structure-based chunking.
 * For Markdown: splits by headings (# ## ### etc.), keeping heading hierarchy.
 * For plain text: splits by double newlines (paragraphs), grouping small ones.
 */
object StructureChunker {

    private const val MIN_CHUNK_SIZE = 200
    private const val MAX_CHUNK_SIZE = 1500

    fun chunk(doc: DocumentLoader.Document): List<DocumentChunk> {
        return when (doc.type) {
            DocumentLoader.DocumentType.MARKDOWN -> chunkMarkdown(doc)
            DocumentLoader.DocumentType.TEXT -> chunkPlainText(doc)
        }
    }

    private fun chunkMarkdown(doc: DocumentLoader.Document): List<DocumentChunk> {
        val lines = doc.content.lines()
        val sections = mutableListOf<MarkdownSection>()

        var currentHeading = doc.source
        var currentLevel = 0
        val headingStack = mutableListOf<String>() // for building section path
        val buffer = StringBuilder()

        for (line in lines) {
            val headingMatch = Regex("^(#{1,6})\\s+(.+)").find(line)
            if (headingMatch != null) {
                // Flush previous section
                if (buffer.isNotBlank()) {
                    sections.add(
                        MarkdownSection(
                            title = currentHeading,
                            sectionPath = headingStack.joinToString(" > ").ifEmpty { doc.source },
                            text = buffer.toString().trim()
                        )
                    )
                    buffer.clear()
                }

                val level = headingMatch.groupValues[1].length
                val title = headingMatch.groupValues[2].trim()

                // Update heading stack
                while (headingStack.size >= level) {
                    headingStack.removeLastOrNull()
                }
                headingStack.add(title)

                currentHeading = title
                currentLevel = level
            } else {
                buffer.appendLine(line)
            }
        }

        // Flush last section
        if (buffer.isNotBlank()) {
            sections.add(
                MarkdownSection(
                    title = currentHeading,
                    sectionPath = headingStack.joinToString(" > ").ifEmpty { doc.source },
                    text = buffer.toString().trim()
                )
            )
        }

        // Merge small sections, split large ones
        return sections
            .filter { it.text.isNotBlank() }
            .flatMapIndexed { index, section ->
                if (section.text.length > MAX_CHUNK_SIZE) {
                    // Split large section into sub-chunks by paragraphs
                    splitByParagraphs(section.text, MIN_CHUNK_SIZE).mapIndexed { subIdx, text ->
                        DocumentChunk(
                            chunkId = "${doc.source}:struct:$index.$subIdx",
                            source = doc.source,
                            title = section.title,
                            section = section.sectionPath,
                            text = text,
                            strategy = "structure"
                        )
                    }
                } else {
                    listOf(
                        DocumentChunk(
                            chunkId = "${doc.source}:struct:$index",
                            source = doc.source,
                            title = section.title,
                            section = section.sectionPath,
                            text = section.text,
                            strategy = "structure"
                        )
                    )
                }
            }
    }

    private fun chunkPlainText(doc: DocumentLoader.Document): List<DocumentChunk> {
        val paragraphs = doc.content.split(Regex("\\n\\s*\\n"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        // Group small paragraphs together
        val chunks = mutableListOf<DocumentChunk>()
        val buffer = StringBuilder()
        var chunkIndex = 0

        for (paragraph in paragraphs) {
            if (buffer.length + paragraph.length > MAX_CHUNK_SIZE && buffer.isNotEmpty()) {
                chunks.add(
                    DocumentChunk(
                        chunkId = "${doc.source}:struct:$chunkIndex",
                        source = doc.source,
                        title = "Section ${chunkIndex + 1}",
                        section = doc.source,
                        text = buffer.toString().trim(),
                        strategy = "structure"
                    )
                )
                chunkIndex++
                buffer.clear()
            }
            if (buffer.isNotEmpty()) buffer.append("\n\n")
            buffer.append(paragraph)
        }

        if (buffer.isNotBlank()) {
            chunks.add(
                DocumentChunk(
                    chunkId = "${doc.source}:struct:$chunkIndex",
                    source = doc.source,
                    title = "Section ${chunkIndex + 1}",
                    section = doc.source,
                    text = buffer.toString().trim(),
                    strategy = "structure"
                )
            )
        }

        return chunks
    }

    /** Split text by paragraphs, grouping to meet minimum size */
    private fun splitByParagraphs(text: String, minSize: Int): List<String> {
        val paragraphs = text.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }
        val result = mutableListOf<String>()
        val buffer = StringBuilder()

        for (paragraph in paragraphs) {
            if (buffer.isNotEmpty()) buffer.append("\n\n")
            buffer.append(paragraph)
            if (buffer.length >= minSize) {
                result.add(buffer.toString())
                buffer.clear()
            }
        }
        if (buffer.isNotBlank()) {
            if (result.isNotEmpty() && buffer.length < minSize / 2) {
                // Merge small tail with last chunk
                result[result.lastIndex] = result.last() + "\n\n" + buffer.toString()
            } else {
                result.add(buffer.toString())
            }
        }

        return result
    }

    private data class MarkdownSection(
        val title: String,
        val sectionPath: String,
        val text: String
    )
}
