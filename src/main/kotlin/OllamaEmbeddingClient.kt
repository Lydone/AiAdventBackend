import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.sqrt

/**
 * Client for generating embeddings via local Ollama instance.
 * Default model: nomic-embed-text (768 dimensions).
 * Embeddings are L2-normalized for stable cosine similarity.
 */
object OllamaEmbeddingClient {

    private const val BASE_URL = "http://localhost:11434"
    private const val MODEL = "bge-m3"

    private val httpClient = HttpClient(CIO) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 120_000
            connectTimeoutMillis = 10_000
        }
    }

    /**
     * Generate embedding for a single text.
     * Returns a float array (vector).
     */
    suspend fun embed(text: String): FloatArray {
        val response: EmbeddingResponse = httpClient.post("$BASE_URL/api/embeddings") {
            contentType(ContentType.Application.Json)
            setBody(EmbeddingRequest(model = MODEL, prompt = text))
        }.body()

        return response.embedding.toFloatArray().l2Normalize()
    }

    /** L2 normalize a vector in-place (returns new array with length 1.0) */
    private fun FloatArray.l2Normalize(): FloatArray {
        var sumSquares = 0.0
        for (v in this) sumSquares += v * v
        val norm = sqrt(sumSquares).toFloat()
        if (norm == 0f) return this
        return FloatArray(size) { this[it] / norm }
    }

    /**
     * Generate embeddings for multiple texts.
     * Processes sequentially (Ollama handles one request at a time anyway).
     */
    suspend fun embedBatch(texts: List<String>, onProgress: ((Int, Int) -> Unit)? = null): List<FloatArray> {
        return texts.mapIndexed { index, text ->
            onProgress?.invoke(index + 1, texts.size)
            embed(text)
        }
    }

    /** Check if Ollama is reachable and model is available */
    suspend fun healthCheck(): String {
        return try {
            val testEmbedding = embed("test")
            "OK: Ollama reachable, model=$MODEL, dimensions=${testEmbedding.size}"
        } catch (e: Exception) {
            "ERROR: ${e.message}"
        }
    }

    @Serializable
    private data class EmbeddingRequest(
        val model: String,
        val prompt: String
    )

    @Serializable
    private data class EmbeddingResponse(
        val embedding: List<Float>
    )
}
