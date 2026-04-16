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
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

fun main() {
    val port = 3001

    // Initialize database and scheduler
    DocumentDatabase.init()

    // Ensure reports directory exists
    File("reports").mkdirs()
    File("docs").mkdirs()

    println("=== Weather MCP Server ===")
    println("Port: $port")
    println("Endpoint: http://0.0.0.0:$port/mcp")
    println("Tools: get_weather, get_forecast, start_monitoring, stop_monitoring, get_weather_summary,")
    println("       collect_weather_data, summarize_data, save_report")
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
            version = "3.0.0"
        ),
        options = ServerOptions(
            capabilities = ServerCapabilities(
                tools = ServerCapabilities.Tools(listChanged = true)
            )
        )
    )

    registerDocumentTools(server)
    registerDiagnosticTool(server)

    return server
}
