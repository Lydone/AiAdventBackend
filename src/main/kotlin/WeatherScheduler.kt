import kotlinx.coroutines.*

/**
 * Background scheduler that checks active monitoring tasks every minute
 * and collects weather data when it's time.
 */
object WeatherScheduler {

    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        if (job != null) return

        job = scope.launch {
            println("[Scheduler] Started, checking tasks every 60 seconds")
            while (isActive) {
                try {
                    tick()
                } catch (e: Exception) {
                    println("[Scheduler] Error during tick: ${e.message}")
                }
                delay(60_000L)
            }
        }
    }

    private suspend fun tick() {
        val tasks = WeatherDatabase.getActiveTasks()
        if (tasks.isEmpty()) return

        val nowSeconds = System.currentTimeMillis() / 1000

        for (task in tasks) {
            val intervalSeconds = task.intervalMinutes * 60L
            val lastRun = task.lastRunAt ?: 0L
            val elapsed = nowSeconds - lastRun

            if (elapsed >= intervalSeconds) {
                collect(task, nowSeconds)
            }
        }
    }

    private suspend fun collect(task: WeatherDatabase.MonitoringTask, nowSeconds: Long) {
        try {
            val weather = OpenMeteoClient.currentWeather(task.latitude, task.longitude)

            WeatherDatabase.insertRecord(
                taskId = task.id,
                city = task.city,
                temperature = weather.temperature,
                humidity = weather.humidity,
                windSpeed = weather.windSpeed,
                description = weather.description
            )

            WeatherDatabase.updateLastRunAt(task.id, nowSeconds)

            println("[Scheduler] Collected: ${task.city} — ${weather.temperature}°C, ${weather.description}")
        } catch (e: Exception) {
            println("[Scheduler] Failed to collect for ${task.city}: ${e.message}")
        }
    }
}
