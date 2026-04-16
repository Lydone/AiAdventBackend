import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.sql.Connection
import java.sql.DriverManager
import kotlin.math.sqrt

/**
 * SQLite storage for document index: chunks + embeddings.
 * Supports cosine similarity search over stored vectors.
 */
object DocumentDatabase {

    private const val DB_FILE = "document_index.db"
    private lateinit var connection: Connection

    fun init() {
        connection = DriverManager.getConnection("jdbc:sqlite:$DB_FILE")
        connection.createStatement().use { stmt ->
            stmt.executeUpdate(
                """
                CREATE TABLE IF NOT EXISTS document_chunks (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    chunk_id TEXT NOT NULL UNIQUE,
                    source TEXT NOT NULL,
                    title TEXT NOT NULL,
                    section TEXT NOT NULL,
                    strategy TEXT NOT NULL,
                    text TEXT NOT NULL,
                    embedding BLOB,
                    char_offset INTEGER DEFAULT 0,
                    created_at INTEGER NOT NULL DEFAULT (strftime('%s','now'))
                )
                """.trimIndent()
            )
            stmt.executeUpdate(
                """
                CREATE TABLE IF NOT EXISTS indexing_runs (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    strategy TEXT NOT NULL,
                    document_count INTEGER NOT NULL,
                    chunk_count INTEGER NOT NULL,
                    avg_chunk_size REAL NOT NULL,
                    min_chunk_size INTEGER NOT NULL,
                    max_chunk_size INTEGER NOT NULL,
                    total_chars INTEGER NOT NULL,
                    embedding_dimensions INTEGER DEFAULT 0,
                    created_at INTEGER NOT NULL DEFAULT (strftime('%s','now'))
                )
                """.trimIndent()
            )
            // Index for faster filtering by strategy
            stmt.executeUpdate(
                "CREATE INDEX IF NOT EXISTS idx_chunks_strategy ON document_chunks(strategy)"
            )
        }
    }

    // --- Storing chunks ---

    fun clearByStrategy(strategy: String) {
        connection.prepareStatement(
            "DELETE FROM document_chunks WHERE strategy = ?"
        ).use { ps ->
            ps.setString(1, strategy)
            ps.executeUpdate()
        }
    }

    fun insertChunk(chunk: DocumentChunk, embedding: FloatArray?) {
        connection.prepareStatement(
            """
            INSERT OR REPLACE INTO document_chunks 
            (chunk_id, source, title, section, strategy, text, embedding, char_offset)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, chunk.chunkId)
            ps.setString(2, chunk.source)
            ps.setString(3, chunk.title)
            ps.setString(4, chunk.section)
            ps.setString(5, chunk.strategy)
            ps.setString(6, chunk.text)
            ps.setBytes(7, embedding?.toByteArray())
            ps.setInt(8, chunk.charOffset)
            ps.executeUpdate()
        }
    }

    fun saveIndexingRun(
        strategy: String,
        documentCount: Int,
        chunks: List<DocumentChunk>,
        embeddingDimensions: Int
    ) {
        val sizes = chunks.map { it.text.length }
        connection.prepareStatement(
            """
            INSERT INTO indexing_runs 
            (strategy, document_count, chunk_count, avg_chunk_size, min_chunk_size, max_chunk_size, total_chars, embedding_dimensions)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, strategy)
            ps.setInt(2, documentCount)
            ps.setInt(3, chunks.size)
            ps.setDouble(4, sizes.average())
            ps.setInt(5, sizes.min())
            ps.setInt(6, sizes.max())
            ps.setInt(7, sizes.sum())
            ps.setInt(8, embeddingDimensions)
            ps.executeUpdate()
        }
    }

    // --- Search ---

    data class SearchResult(
        val chunkId: String,
        val source: String,
        val title: String,
        val section: String,
        val text: String,
        val score: Double
    )

    /**
     * Cosine similarity search: brute-force over all chunks with given strategy.
     * Returns top-K results sorted by similarity (descending).
     */
    fun search(queryEmbedding: FloatArray, strategy: String, topK: Int = 5): List<SearchResult> {
        val results = mutableListOf<SearchResult>()

        val sql = if (strategy == "all") {
            "SELECT chunk_id, source, title, section, text, embedding FROM document_chunks WHERE embedding IS NOT NULL"
        } else {
            "SELECT chunk_id, source, title, section, text, embedding FROM document_chunks WHERE strategy = ? AND embedding IS NOT NULL"
        }

        connection.prepareStatement(sql).use { ps ->
            if (strategy != "all") {
                ps.setString(1, strategy)
            }
            val rs = ps.executeQuery()

            while (rs.next()) {
                val embeddingBytes = rs.getBytes("embedding") ?: continue
                val embedding = embeddingBytes.toFloatArray()
                val score = cosineSimilarity(queryEmbedding, embedding)

                results.add(
                    SearchResult(
                        chunkId = rs.getString("chunk_id"),
                        source = rs.getString("source"),
                        title = rs.getString("title"),
                        section = rs.getString("section"),
                        text = rs.getString("text"),
                        score = score
                    )
                )
            }
        }

        return results.sortedByDescending { it.score }.take(topK)
    }

    // --- Stats ---

    fun getStats(): String {
        val sb = StringBuilder()

        connection.createStatement().use { stmt ->
            val rs = stmt.executeQuery(
                """
                SELECT strategy, COUNT(*) as cnt, 
                       AVG(LENGTH(text)) as avg_len,
                       MIN(LENGTH(text)) as min_len,
                       MAX(LENGTH(text)) as max_len
                FROM document_chunks 
                GROUP BY strategy
                """.trimIndent()
            )
            sb.appendLine("=== Index Stats ===")
            while (rs.next()) {
                sb.appendLine("Strategy: ${rs.getString("strategy")}")
                sb.appendLine("  Chunks: ${rs.getInt("cnt")}")
                sb.appendLine("  Avg size: ${"%.0f".format(rs.getDouble("avg_len"))} chars")
                sb.appendLine("  Min/Max: ${rs.getInt("min_len")} / ${rs.getInt("max_len")} chars")
            }
        }

        connection.createStatement().use { stmt ->
            val rs = stmt.executeQuery(
                "SELECT * FROM indexing_runs ORDER BY created_at DESC LIMIT 5"
            )
            sb.appendLine("\n=== Recent Indexing Runs ===")
            while (rs.next()) {
                sb.appendLine("${rs.getString("strategy")}: ${rs.getInt("chunk_count")} chunks, " +
                        "avg ${"%.0f".format(rs.getDouble("avg_chunk_size"))} chars, " +
                        "dims=${rs.getInt("embedding_dimensions")}")
            }
        }

        return sb.toString()
    }

    // --- Helpers ---

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Double {
        if (a.size != b.size) return 0.0
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom == 0.0) 0.0 else dot / denom
    }

    private fun FloatArray.toByteArray(): ByteArray {
        val buffer = ByteBuffer.allocate(size * 4).order(ByteOrder.LITTLE_ENDIAN)
        forEach { buffer.putFloat(it) }
        return buffer.array()
    }

    private fun ByteArray.toFloatArray(): FloatArray {
        val buffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(size / 4) { buffer.getFloat() }
    }
}
