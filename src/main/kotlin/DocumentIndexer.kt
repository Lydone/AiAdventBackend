/**
 * Orchestrates the full document indexing pipeline:
 * load → chunk → embed → store.
 */
object DocumentIndexer {

    data class IndexingResult(
        val strategy: String,
        val documentCount: Int,
        val chunkCount: Int,
        val avgChunkSize: Int,
        val minChunkSize: Int,
        val maxChunkSize: Int,
        val embeddingDimensions: Int
    )

    /**
     * Run the full indexing pipeline for a given strategy.
     *
     * @param docsPath path to directory with documents
     * @param strategy "fixed" or "structure"
     * @return indexing statistics
     */
    suspend fun index(docsPath: String, strategy: String): IndexingResult {
        // 1. Load documents
        val documents = DocumentLoader.loadFromDirectory(docsPath)
        if (documents.isEmpty()) {
            throw IllegalStateException("No documents found in $docsPath")
        }
        println("[Indexer] Loaded ${documents.size} documents")
        println(DocumentLoader.stats(documents))

        // 2. Chunk
        val chunks = documents.flatMap { doc ->
            when (strategy) {
                "fixed" -> FixedSizeChunker.chunk(doc)
                "structure" -> StructureChunker.chunk(doc)
                else -> throw IllegalArgumentException("Unknown strategy: $strategy. Use 'fixed' or 'structure'.")
            }
        }
        println("[Indexer] Strategy '$strategy': ${chunks.size} chunks")

        // 3. Clear old data for this strategy
        DocumentDatabase.clearByStrategy(strategy)

        // 4. Generate embeddings and store
        var dimensions = 0
        chunks.forEachIndexed { index, chunk ->
            val embedding = try {
                val emb = OllamaEmbeddingClient.embed(chunk.text)
                dimensions = emb.size
                emb
            } catch (e: Exception) {
                println("[Indexer] WARNING: Failed to embed chunk ${chunk.chunkId}: ${e.message}")
                null
            }

            DocumentDatabase.insertChunk(chunk, embedding)

            if ((index + 1) % 10 == 0 || index == chunks.lastIndex) {
                println("[Indexer] Embedded ${index + 1}/${chunks.size}")
            }
        }

        // 5. Save run metadata
        DocumentDatabase.saveIndexingRun(
            strategy = strategy,
            documentCount = documents.size,
            chunks = chunks,
            embeddingDimensions = dimensions
        )

        val sizes = chunks.map { it.text.length }
        return IndexingResult(
            strategy = strategy,
            documentCount = documents.size,
            chunkCount = chunks.size,
            avgChunkSize = sizes.average().toInt(),
            minChunkSize = sizes.min(),
            maxChunkSize = sizes.max(),
            embeddingDimensions = dimensions
        )
    }

    /**
     * Search the index with a natural language query.
     */
    suspend fun search(query: String, strategy: String = "all", topK: Int = 5): List<DocumentDatabase.SearchResult> {
        val queryEmbedding = OllamaEmbeddingClient.embed(query)
        return DocumentDatabase.search(queryEmbedding, strategy, topK)
    }

    /**
     * Compare both strategies by running the same queries against each.
     */
    suspend fun compareStrategies(queries: List<String>, topK: Int = 3): String {
        val sb = StringBuilder()
        sb.appendLine("=== Сравнение стратегий чанкинга ===\n")

        // Index stats
        sb.appendLine(DocumentDatabase.getStats())
        sb.appendLine()

        for (query in queries) {
            sb.appendLine("--- Запрос: \"$query\" ---\n")

            for (strategy in listOf("fixed", "structure")) {
                val results = search(query, strategy, topK)
                sb.appendLine("  [$strategy] Top-$topK:")
                if (results.isEmpty()) {
                    sb.appendLine("    (нет результатов)")
                } else {
                    results.forEachIndexed { i, r ->
                        sb.appendLine("    ${i + 1}. [${r.source}] ${r.title} (score: ${"%.4f".format(r.score)})")
                        sb.appendLine("       ${r.text.take(120)}...")
                    }
                }
                sb.appendLine()
            }
        }

        return sb.toString()
    }
}
