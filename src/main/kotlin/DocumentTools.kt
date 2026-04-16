import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Registers document indexing and search tools on the MCP server.
 */
fun registerDocumentTools(server: Server) {

    // --- Tool: index_documents ---
    server.addTool(
        name = "index_documents",
        description = "Проиндексировать документы (.md, .txt) из папки docs/. " +
                "Разбивает на чанки, генерирует эмбеддинги через Ollama и сохраняет в индекс. " +
                "Поддерживает две стратегии: 'fixed' (фиксированный размер) и 'structure' (по заголовкам/разделам).",
        inputSchema = ToolSchema(
            properties = buildJsonObject {
                put("strategy", buildJsonObject {
                    put("type", "string")
                    put("description", "Стратегия чанкинга: 'fixed' или 'structure'")
                })
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "Путь к папке с документами (по умолчанию: docs)")
                })
            },
            required = listOf("strategy")
        )
    ) { request ->
        val strategy = request.arguments?.get("strategy")?.jsonPrimitive?.content
            ?: return@addTool CallToolResult(
                content = listOf(TextContent(text = "Ошибка: параметр strategy обязателен ('fixed' или 'structure')")),
                isError = true
            )

        if (strategy !in listOf("fixed", "structure")) {
            return@addTool CallToolResult(
                content = listOf(TextContent(text = "Ошибка: strategy должен быть 'fixed' или 'structure'")),
                isError = true
            )
        }

        val path = request.arguments?.get("path")?.jsonPrimitive?.content ?: "docs"

        try {
            val result = DocumentIndexer.index(path, strategy)

            val text = buildString {
                appendLine("Индексация завершена!")
                appendLine("Стратегия: ${result.strategy}")
                appendLine("Документов: ${result.documentCount}")
                appendLine("Чанков: ${result.chunkCount}")
                appendLine("Размер чанков: avg=${result.avgChunkSize}, min=${result.minChunkSize}, max=${result.maxChunkSize}")
                appendLine("Размерность эмбеддингов: ${result.embeddingDimensions}")
            }

            CallToolResult(content = listOf(TextContent(text = text)))
        } catch (e: Exception) {
            CallToolResult(
                content = listOf(TextContent(text = "Ошибка индексации: ${e.message}")),
                isError = true
            )
        }
    }

    // --- Tool: search_documents ---
    server.addTool(
        name = "search_documents",
        description = "Поиск по проиндексированным документам. " +
                "Принимает текстовый запрос, возвращает наиболее релевантные чанки. " +
                "Можно искать по конкретной стратегии или по всем сразу.",
        inputSchema = ToolSchema(
            properties = buildJsonObject {
                put("query", buildJsonObject {
                    put("type", "string")
                    put("description", "Поисковый запрос на естественном языке")
                })
                put("strategy", buildJsonObject {
                    put("type", "string")
                    put("description", "Стратегия: 'fixed', 'structure' или 'all' (по умолчанию: all)")
                })
                put("top_k", buildJsonObject {
                    put("type", "number")
                    put("description", "Количество результатов (1-20, по умолчанию 5)")
                })
            },
            required = listOf("query")
        )
    ) { request ->
        val query = request.arguments?.get("query")?.jsonPrimitive?.content
            ?: return@addTool CallToolResult(
                content = listOf(TextContent(text = "Ошибка: параметр query обязателен")),
                isError = true
            )

        val strategy = request.arguments?.get("strategy")?.jsonPrimitive?.content ?: "all"
        val topK = request.arguments?.get("top_k")?.jsonPrimitive?.int?.coerceIn(1, 20) ?: 5

        try {
            val results = DocumentIndexer.search(query, strategy, topK)

            val text = if (results.isEmpty()) {
                "Ничего не найдено по запросу: \"$query\" (стратегия: $strategy). Убедитесь, что индекс создан (index_documents)."
            } else {
                buildString {
                    appendLine("Результаты поиска: \"$query\" (стратегия: $strategy, top-$topK)")
                    appendLine()
                    results.forEachIndexed { i, r ->
                        appendLine("${i + 1}. [score: ${"%.4f".format(r.score)}]")
                        appendLine("   Источник: ${r.source} > ${r.title}")
                        appendLine("   Раздел: ${r.section}")
                        appendLine("   Текст: ${r.text.take(300)}")
                        appendLine()
                    }
                }
            }

            CallToolResult(content = listOf(TextContent(text = text)))
        } catch (e: Exception) {
            CallToolResult(
                content = listOf(TextContent(text = "Ошибка поиска: ${e.message}")),
                isError = true
            )
        }
    }

    // --- Tool: index_stats ---
    server.addTool(
        name = "index_stats",
        description = "Показать статистику индекса документов: количество чанков, " +
                "размеры, сравнение стратегий.",
        inputSchema = ToolSchema(
            properties = buildJsonObject {},
            required = emptyList()
        )
    ) { _ ->
        try {
            val stats = DocumentDatabase.getStats()
            CallToolResult(content = listOf(TextContent(text = stats)))
        } catch (e: Exception) {
            CallToolResult(
                content = listOf(TextContent(text = "Ошибка: ${e.message}")),
                isError = true
            )
        }
    }

    // --- Tool: compare_strategies ---
    server.addTool(
        name = "compare_strategies",
        description = "Сравнить стратегии чанкинга на тестовых запросах. " +
                "Показывает top-K результаты для каждой стратегии по каждому запросу.",
        inputSchema = ToolSchema(
            properties = buildJsonObject {
                put("queries", buildJsonObject {
                    put("type", "string")
                    put("description", "Тестовые запросы через запятую (например: 'установка, API, ошибки')")
                })
                put("top_k", buildJsonObject {
                    put("type", "number")
                    put("description", "Количество результатов на запрос (по умолчанию 3)")
                })
            },
            required = listOf("queries")
        )
    ) { request ->
        val queriesRaw = request.arguments?.get("queries")?.jsonPrimitive?.content
            ?: return@addTool CallToolResult(
                content = listOf(TextContent(text = "Ошибка: параметр queries обязателен")),
                isError = true
            )

        val queries = queriesRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val topK = request.arguments?.get("top_k")?.jsonPrimitive?.int?.coerceIn(1, 10) ?: 3

        try {
            val comparison = DocumentIndexer.compareStrategies(queries, topK)
            CallToolResult(content = listOf(TextContent(text = comparison)))
        } catch (e: Exception) {
            CallToolResult(
                content = listOf(TextContent(text = "Ошибка сравнения: ${e.message}")),
                isError = true
            )
        }
    }
}
