import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Client for Open-Meteo Geocoding + Weather Forecast APIs.
 * No API key required.
 */
object OpenMeteoClient {

    private val httpClient = HttpClient(CIO) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
    }

    /** Resolve city name to coordinates via Open-Meteo Geocoding API */
    suspend fun geocode(city: String): GeoLocation {
        val response: GeocodingResponse = httpClient.get(
            "https://geocoding-api.open-meteo.com/v1/search"
        ) {
            parameter("name", city)
            parameter("count", 1)
            parameter("language", "ru")
        }.body()

        val result = response.results?.firstOrNull()
            ?: throw IllegalArgumentException("Город '$city' не найден")

        return GeoLocation(
            name = result.name,
            country = result.country ?: "",
            latitude = result.latitude,
            longitude = result.longitude
        )
    }

    /** Get current weather for given coordinates */
    suspend fun currentWeather(lat: Double, lon: Double): CurrentWeather {
        val response: ForecastResponse = httpClient.get(
            "https://api.open-meteo.com/v1/forecast"
        ) {
            parameter("latitude", lat)
            parameter("longitude", lon)
            parameter("current", "temperature_2m,relative_humidity_2m,wind_speed_10m,weather_code")
            parameter("timezone", "auto")
        }.body()

        val current = response.current
            ?: throw IllegalStateException("Нет данных о текущей погоде")

        return CurrentWeather(
            temperature = current.temperature2m,
            humidity = current.relativeHumidity2m,
            windSpeed = current.windSpeed10m,
            description = weatherCodeToDescription(current.weatherCode)
        )
    }

    /** Get daily forecast for given coordinates */
    suspend fun forecast(lat: Double, lon: Double, days: Int): List<DayForecast> {
        val response: ForecastResponse = httpClient.get(
            "https://api.open-meteo.com/v1/forecast"
        ) {
            parameter("latitude", lat)
            parameter("longitude", lon)
            parameter("daily", "temperature_2m_max,temperature_2m_min,weather_code,precipitation_sum")
            parameter("forecast_days", days.coerceIn(1, 7))
            parameter("timezone", "auto")
        }.body()

        val daily = response.daily
            ?: throw IllegalStateException("Нет данных прогноза")

        return daily.time.indices.map { i ->
            DayForecast(
                date = daily.time[i],
                tempMax = daily.temperatureMax[i],
                tempMin = daily.temperatureMin[i],
                precipitation = daily.precipitationSum[i],
                description = weatherCodeToDescription(daily.weatherCode[i])
            )
        }
    }

    /** WMO Weather interpretation codes → human-readable description */
    private fun weatherCodeToDescription(code: Int): String = when (code) {
        0 -> "Ясно"
        1 -> "Преимущественно ясно"
        2 -> "Переменная облачность"
        3 -> "Пасмурно"
        45, 48 -> "Туман"
        51, 53, 55 -> "Морось"
        56, 57 -> "Ледяная морось"
        61, 63, 65 -> "Дождь"
        66, 67 -> "Ледяной дождь"
        71, 73, 75 -> "Снег"
        77 -> "Снежная крупа"
        80, 81, 82 -> "Ливень"
        85, 86 -> "Снегопад"
        95 -> "Гроза"
        96, 99 -> "Гроза с градом"
        else -> "Код: $code"
    }
}

// --- Data classes ---

data class GeoLocation(
    val name: String,
    val country: String,
    val latitude: Double,
    val longitude: Double
)

data class CurrentWeather(
    val temperature: Double,
    val humidity: Int,
    val windSpeed: Double,
    val description: String
)

data class DayForecast(
    val date: String,
    val tempMax: Double,
    val tempMin: Double,
    val precipitation: Double,
    val description: String
)

// --- API response models ---

@Serializable
data class GeocodingResponse(
    val results: List<GeocodingResult>? = null
)

@Serializable
data class GeocodingResult(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val country: String? = null
)

@Serializable
data class ForecastResponse(
    val current: CurrentData? = null,
    val daily: DailyData? = null
)

@Serializable
data class CurrentData(
    @SerialName("temperature_2m") val temperature2m: Double,
    @SerialName("relative_humidity_2m") val relativeHumidity2m: Int = 0,
    @SerialName("wind_speed_10m") val windSpeed10m: Double = 0.0,
    @SerialName("weather_code") val weatherCode: Int = 0
)

@Serializable
data class DailyData(
    val time: List<String>,
    @SerialName("temperature_2m_max") val temperatureMax: List<Double>,
    @SerialName("temperature_2m_min") val temperatureMin: List<Double>,
    @SerialName("weather_code") val weatherCode: List<Int>,
    @SerialName("precipitation_sum") val precipitationSum: List<Double>
)
