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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

fun main() {
    val port = 3001

    // Initialize database and scheduler
    WeatherDatabase.init()
    WeatherScheduler.start(CoroutineScope(Dispatchers.Default))

    println("=== Weather MCP Server ===")
    println("Port: $port")
    println("Endpoint: http://0.0.0.0:$port/mcp")
    println("Tools: get_weather, get_forecast, start_monitoring, stop_monitoring, get_weather_summary")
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
            version = "2.0.0"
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

    // --- Tool 3: start_monitoring ---
    server.addTool(
        name = "start_monitoring",
        description = "Запустить периодический сбор погоды для города. " +
                "Данные будут собираться автоматически с заданным интервалом. " +
                "Используй get_weather_summary для получения сводки.",
        inputSchema = ToolSchema(
            properties = buildJsonObject {
                put("city", buildJsonObject {
                    put("type", "string")
                    put("description", "Название города (например: Москва, Berlin, Tokyo)")
                })
                put("interval_minutes", buildJsonObject {
                    put("type", "number")
                    put("description", "Интервал сбора данных в минутах (1-1440, по умолчанию 60)")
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

        val intervalMinutes = request.arguments?.get("interval_minutes")
            ?.jsonPrimitive?.int?.coerceIn(1, 1440) ?: 60

        try {
            val location = OpenMeteoClient.geocode(city)
            val taskId = WeatherDatabase.createTask(
                city = location.name,
                latitude = location.latitude,
                longitude = location.longitude,
                intervalMinutes = intervalMinutes
            )

            val text = buildString {
                appendLine("Мониторинг запущен:")
                appendLine("Город: ${location.name}, ${location.country}")
                appendLine("Интервал: каждые $intervalMinutes мин.")
                appendLine("ID задачи: $taskId")
                appendLine("Первый сбор произойдёт в течение 1 минуты.")
            }

            CallToolResult(content = listOf(TextContent(text = text)))
        } catch (e: Exception) {
            CallToolResult(
                content = listOf(TextContent(text = "Ошибка: ${e.message}")),
                isError = true
            )
        }
    }

    // --- Tool 4: stop_monitoring ---
    server.addTool(
        name = "stop_monitoring",
        description = "Остановить периодический сбор погоды для города.",
        inputSchema = ToolSchema(
            properties = buildJsonObject {
                put("city", buildJsonObject {
                    put("type", "string")
                    put("description", "Название города, для которого остановить мониторинг")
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

        val deactivated = WeatherDatabase.deactivateByCity(city)

        val text = if (deactivated > 0) {
            "Мониторинг для '$city' остановлен (задач деактивировано: $deactivated)."
        } else {
            "Активный мониторинг для '$city' не найден."
        }

        CallToolResult(content = listOf(TextContent(text = text)))
    }

    // --- Tool 5: get_weather_summary ---
    server.addTool(
        name = "get_weather_summary",
        description = "Получить агрегированную сводку собранных данных мониторинга погоды. " +
                "Возвращает среднюю, минимальную и максимальную температуру, влажность, " +
                "скорость ветра и количество измерений за указанный период.",
        inputSchema = ToolSchema(
            properties = buildJsonObject {
                put("city", buildJsonObject {
                    put("type", "string")
                    put("description", "Название города")
                })
                put("hours", buildJsonObject {
                    put("type", "number")
                    put("description", "За сколько часов показать сводку (1-168, по умолчанию 24)")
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

        val hours = request.arguments?.get("hours")
            ?.jsonPrimitive?.int?.coerceIn(1, 168) ?: 24

        val summary = WeatherDatabase.getSummary(city, hours)

        if (summary == null) {
            return@addTool CallToolResult(
                content = listOf(TextContent(text = "Нет данных мониторинга для '$city' за последние $hours ч. Возможно, мониторинг не запущен — используйте start_monitoring."))
            )
        }

        val text = buildString {
            appendLine("Сводка мониторинга: ${summary.city} (за $hours ч.)")
            appendLine("Измерений: ${summary.recordCount}")
            appendLine()
            appendLine("Температура:")
            appendLine("  средняя: ${"%.1f".format(summary.avgTemperature)}°C")
            appendLine("  мин: ${summary.minTemperature}°C")
            appendLine("  макс: ${summary.maxTemperature}°C")
            appendLine()
            appendLine("Влажность (средняя): ${"%.0f".format(summary.avgHumidity)}%")
            appendLine("Ветер (средний): ${"%.1f".format(summary.avgWindSpeed)} км/ч")
            appendLine("Последнее состояние: ${summary.lastDescription}")
        }

        CallToolResult(content = listOf(TextContent(text = text)))
    }

    return server
}
