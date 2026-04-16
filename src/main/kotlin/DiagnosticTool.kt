import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.json.buildJsonObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.sql.DriverManager
import kotlin.math.sqrt

/**
 * Diagnostic tool: dumps first few values of stored embeddings
 * and computes similarity between two random chunks.
 * Use this to verify embeddings are actually different.
 */
fun registerDiagnosticTool(server: Server) {
    server.addTool(
        name = "diagnose_embeddings",
        description = "Диагностика: проверить, действительно ли у чанков разные эмбеддинги. " +
                "Показывает первые значения векторов и similarity между двумя чанками.",
        inputSchema = ToolSchema(
            properties = buildJsonObject {},
            required = emptyList()
        )
    ) { _ ->
        try {
            val conn = DriverManager.getConnection("jdbc:sqlite:document_index.db")
            val sb = StringBuilder()
            sb.appendLine("=== Embedding Diagnostic ===\n")

            // Get first 3 chunks with embeddings
            val chunks = mutableListOf<Triple<String, String, FloatArray>>()
            conn.prepareStatement(
                "SELECT chunk_id, text, embedding FROM document_chunks WHERE embedding IS NOT NULL LIMIT 3"
            ).use { ps ->
                val rs = ps.executeQuery()
                while (rs.next()) {
                    val id = rs.getString("chunk_id")
                    val text = rs.getString("text").take(50)
                    val bytes = rs.getBytes("embedding")
                    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                    val vec = FloatArray(bytes.size / 4) { buffer.getFloat() }
                    chunks.add(Triple(id, text, vec))
                }
            }

            if (chunks.size < 2) {
                conn.close()
                return@addTool CallToolResult(
                    content = listOf(TextContent(text = "Недостаточно чанков с эмбеддингами в базе"))
                )
            }

            // Dump first 10 values of each
            for ((id, text, vec) in chunks) {
                sb.appendLine("Chunk: $id")
                sb.appendLine("  Text: \"$text...\"")
                sb.appendLine("  Dim: ${vec.size}")
                sb.appendLine("  First 10 values: ${vec.take(10).joinToString(", ") { "%.4f".format(it) }}")
                val norm = sqrt(vec.map { it * it }.sum().toDouble())
                sb.appendLine("  L2 norm: ${"%.4f".format(norm)}")
                sb.appendLine()
            }

            // Similarity between first two
            if (chunks.size >= 2) {
                val a = chunks[0].third
                val b = chunks[1].third
                var dot = 0.0
                var normA = 0.0
                var normB = 0.0
                for (i in a.indices) {
                    dot += a[i] * b[i]
                    normA += a[i] * a[i]
                    normB += b[i] * b[i]
                }
                val sim = dot / (sqrt(normA) * sqrt(normB))
                sb.appendLine("Cosine similarity between chunk 0 and chunk 1: ${"%.6f".format(sim)}")
                sb.appendLine("(If ~1.0 — embeddings are IDENTICAL = BUG)")
                sb.appendLine("(If 0.3-0.8 — embeddings look normal)")
            }

            conn.close()
            CallToolResult(content = listOf(TextContent(text = sb.toString())))
        } catch (e: Exception) {
            CallToolResult(
                content = listOf(TextContent(text = "Ошибка: ${e.message}\n${e.stackTraceToString()}")),
                isError = true
            )
        }
    }
}
