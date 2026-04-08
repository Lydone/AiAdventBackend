import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.mcp
import io.modelcontextprotocol.kotlin.sdk.server.mcpStreamableHttp
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

fun main() {
    val port = 3001

    println("=== Weather MCP Server ===")
    println("Port: $port")
    println("Endpoint: http://0.0.0.0:$port/mcp")
    println("Tools: get_weather, get_forecast")
    println()

    embeddedServer(CIO, host = "0.0.0.0", port = port) {
        mcpStreamableHttp {
            createWeatherServer()
        }
    }.start(wait = true)
}

fun createWeatherServer(): Server {
    val server = Server(
        serverInfo = Implementation(
            name = "weather-mcp-server",
            version = "1.0.0"
        ),
        options = ServerOptions(
            capabilities = ServerCapabilities(
                tools = ServerCapabilities.Tools(listChanged = true)
            )
        )
    )

    // --- Tool 1: get_weather ---
    server.addTool(
        name = "get_weather",
        description = "Получить текущую погоду по названию города. " +
                "Возвращает температуру, влажность, скорость ветра и описание.",
        inputSchema = ToolSchema(
            properties = buildJsonObject {
                put("city", buildJsonObject {
                    put("type", "string")
                    put("description", "Название города (например: Москва, Berlin, Tokyo)")
                })
            },
            required = listOf("city")
        )
    ) { request ->
        val city = request.arguments?.get("city")?.jsonPrimitive?.content
            ?: return@addTool CallToolResult(
                content = listOf(TextContent(text = "Ошибка: параметр city обязателен")),
                isError = true
            )

        try {
            val location = OpenMeteoClient.geocode(city)
            val weather = OpenMeteoClient.currentWeather(location.latitude, location.longitude)

            val text = buildString {
                appendLine("Погода в ${location.name}, ${location.country}:")
                appendLine("${weather.description}")
                appendLine("Температура: ${weather.temperature}°C")
                appendLine("Влажность: ${weather.humidity}%")
                appendLine("Ветер: ${weather.windSpeed} км/ч")
            }

            CallToolResult(content = listOf(TextContent(text = text)))
        } catch (e: Exception) {
            CallToolResult(
                content = listOf(TextContent(text = "Ошибка: ${e.message}")),
                isError = true
            )
        }
    }

    // --- Tool 2: get_forecast ---
    server.addTool(
        name = "get_forecast",
        description = "Получить прогноз погоды на несколько дней по названию города. " +
                "Возвращает мин/макс температуру, осадки и описание на каждый день.",
        inputSchema = ToolSchema(
            properties = buildJsonObject {
                put("city", buildJsonObject {
                    put("type", "string")
                    put("description", "Название города (например: Москва, Berlin, Tokyo)")
                })
                put("days", buildJsonObject {
                    put("type", "number")
                    put("description", "Количество дней прогноза (1-7, по умолчанию 3)")
                })
            },
            required = listOf("city")
        )
    ) { request ->
        val city = request.arguments?.get("city")?.jsonPrimitive?.content
            ?: return@addTool CallToolResult(
                content = listOf(TextContent(text = "Ошибка: параметр city обязателен")),
                isError = true
            )

        val days = request.arguments?.get("days")
            ?.jsonPrimitive?.int?.coerceIn(1, 7) ?: 3

        try {
            val location = OpenMeteoClient.geocode(city)
            val forecast = OpenMeteoClient.forecast(location.latitude, location.longitude, days)

            val text = buildString {
                appendLine("Прогноз для ${location.name}, ${location.country} на $days дн.:")
                appendLine()
                forecast.forEach { day ->
                    appendLine("${day.date}: ${day.description}")
                    appendLine("  ${day.tempMin}°C ... ${day.tempMax}°C, осадки: ${day.precipitation} мм")
                }
            }

            CallToolResult(content = listOf(TextContent(text = text)))
        } catch (e: Exception) {
            CallToolResult(
                content = listOf(TextContent(text = "Ошибка: ${e.message}")),
                isError = true
            )
        }
    }

    return server
}
