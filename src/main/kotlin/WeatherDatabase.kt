import java.sql.Connection
import java.sql.DriverManager

/**
 * SQLite storage for weather monitoring tasks and collected data.
 */
object WeatherDatabase {

    private const val DB_FILE = "weather_monitor.db"
    private lateinit var connection: Connection

    fun init() {
        connection = DriverManager.getConnection("jdbc:sqlite:$DB_FILE")
        connection.createStatement().use { stmt ->
            stmt.executeUpdate(
                """
                CREATE TABLE IF NOT EXISTS monitoring_tasks (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    city TEXT NOT NULL,
                    latitude REAL NOT NULL,
                    longitude REAL NOT NULL,
                    interval_minutes INTEGER NOT NULL DEFAULT 60,
                    is_active INTEGER NOT NULL DEFAULT 1,
                    last_run_at INTEGER,
                    created_at INTEGER NOT NULL DEFAULT (strftime('%s','now'))
                )
                """.trimIndent()
            )
            stmt.executeUpdate(
                """
                CREATE TABLE IF NOT EXISTS weather_records (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    task_id INTEGER NOT NULL,
                    city TEXT NOT NULL,
                    temperature REAL NOT NULL,
                    humidity INTEGER NOT NULL,
                    wind_speed REAL NOT NULL,
                    description TEXT NOT NULL,
                    recorded_at INTEGER NOT NULL DEFAULT (strftime('%s','now')),
                    FOREIGN KEY (task_id) REFERENCES monitoring_tasks(id)
                )
                """.trimIndent()
            )
            stmt.executeUpdate(
                """
                    CREATE TABLE IF NOT EXISTS shopping_list (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    item TEXT NOT NULL,
                    reason TEXT,
                    added_at INTEGER NOT NULL DEFAULT (strftime('%s','now'))
            )
                """.trimIndent()
            )
        }
    }

    // --- Monitoring tasks ---

    data class MonitoringTask(
        val id: Long,
        val city: String,
        val latitude: Double,
        val longitude: Double,
        val intervalMinutes: Int,
        val isActive: Boolean,
        val lastRunAt: Long?
    )

    fun createTask(
        city: String,
        latitude: Double,
        longitude: Double,
        intervalMinutes: Int
    ): Long {
        // Deactivate existing tasks for the same city
        connection.prepareStatement(
            "UPDATE monitoring_tasks SET is_active = 0 WHERE city = ? AND is_active = 1"
        ).use { it.setString(1, city); it.executeUpdate() }

        connection.prepareStatement(
            """
            INSERT INTO monitoring_tasks (city, latitude, longitude, interval_minutes)
            VALUES (?, ?, ?, ?)
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, city)
            ps.setDouble(2, latitude)
            ps.setDouble(3, longitude)
            ps.setInt(4, intervalMinutes)
            ps.executeUpdate()
        }

        connection.createStatement().use { stmt ->
            val rs = stmt.executeQuery("SELECT last_insert_rowid()")
            rs.next()
            return rs.getLong(1)
        }
    }

    fun deactivateByCity(city: String): Int {
        connection.prepareStatement(
            "UPDATE monitoring_tasks SET is_active = 0 WHERE LOWER(city) = LOWER(?) AND is_active = 1"
        ).use { ps ->
            ps.setString(1, city)
            return ps.executeUpdate()
        }
    }

    fun getActiveTasks(): List<MonitoringTask> {
        val tasks = mutableListOf<MonitoringTask>()
        connection.createStatement().use { stmt ->
            val rs = stmt.executeQuery(
                "SELECT id, city, latitude, longitude, interval_minutes, is_active, last_run_at FROM monitoring_tasks WHERE is_active = 1"
            )
            while (rs.next()) {
                tasks.add(
                    MonitoringTask(
                        id = rs.getLong("id"),
                        city = rs.getString("city"),
                        latitude = rs.getDouble("latitude"),
                        longitude = rs.getDouble("longitude"),
                        intervalMinutes = rs.getInt("interval_minutes"),
                        isActive = rs.getInt("is_active") == 1,
                        lastRunAt = rs.getLong("last_run_at").let { if (rs.wasNull()) null else it }
                    )
                )
            }
        }
        return tasks
    }

    fun updateLastRunAt(taskId: Long, timestamp: Long) {
        connection.prepareStatement(
            "UPDATE monitoring_tasks SET last_run_at = ? WHERE id = ?"
        ).use { ps ->
            ps.setLong(1, timestamp)
            ps.setLong(2, taskId)
            ps.executeUpdate()
        }
    }

    // --- Weather records ---

    fun insertRecord(
        taskId: Long,
        city: String,
        temperature: Double,
        humidity: Int,
        windSpeed: Double,
        description: String
    ) {
        connection.prepareStatement(
            """
            INSERT INTO weather_records (task_id, city, temperature, humidity, wind_speed, description)
            VALUES (?, ?, ?, ?, ?, ?)
            """.trimIndent()
        ).use { ps ->
            ps.setLong(1, taskId)
            ps.setString(2, city)
            ps.setDouble(3, temperature)
            ps.setInt(4, humidity)
            ps.setDouble(5, windSpeed)
            ps.setString(6, description)
            ps.executeUpdate()
        }
    }

    data class WeatherSummary(
        val city: String,
        val recordCount: Int,
        val avgTemperature: Double,
        val minTemperature: Double,
        val maxTemperature: Double,
        val avgHumidity: Double,
        val avgWindSpeed: Double,
        val lastDescription: String,
        val firstRecordedAt: Long,
        val lastRecordedAt: Long
    )

    fun getSummary(city: String, hours: Int): WeatherSummary? {
        val cutoff = System.currentTimeMillis() / 1000 - hours * 3600L
        connection.prepareStatement(
            """
            SELECT 
                city,
                COUNT(*) as cnt,
                AVG(temperature) as avg_temp,
                MIN(temperature) as min_temp,
                MAX(temperature) as max_temp,
                AVG(humidity) as avg_hum,
                AVG(wind_speed) as avg_wind,
                MIN(recorded_at) as first_at,
                MAX(recorded_at) as last_at
            FROM weather_records
            WHERE LOWER(city) = LOWER(?) AND recorded_at >= ?
            GROUP BY LOWER(city)
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, city)
            ps.setLong(2, cutoff)
            val rs = ps.executeQuery()
            if (!rs.next()) return null

            val count = rs.getInt("cnt")
            if (count == 0) return null

            // Get last description separately
            val lastDesc = getLastDescription(city, cutoff)

            return WeatherSummary(
                city = rs.getString("city"),
                recordCount = count,
                avgTemperature = rs.getDouble("avg_temp"),
                minTemperature = rs.getDouble("min_temp"),
                maxTemperature = rs.getDouble("max_temp"),
                avgHumidity = rs.getDouble("avg_hum"),
                avgWindSpeed = rs.getDouble("avg_wind"),
                lastDescription = lastDesc,
                firstRecordedAt = rs.getLong("first_at"),
                lastRecordedAt = rs.getLong("last_at")
            )
        }
    }

    // --- Shopping list ---

    fun addItem(item: String, reason: String?) {
        connection.prepareStatement(
            "INSERT INTO shopping_list (item, reason) VALUES (?, ?)"
        ).use { ps ->
            ps.setString(1, item)
            ps.setString(2, reason)
            ps.executeUpdate()
        }
    }

    fun listItems(): List<String> {
        val items = mutableListOf<String>()
        connection.createStatement().use { stmt ->
            val rs = stmt.executeQuery(
                "SELECT item, reason FROM shopping_list ORDER BY added_at ASC"
            )
            while (rs.next()) {
                val item = rs.getString("item")
                val reason = rs.getString("reason")
                items.add(if (reason != null) "$item ($reason)" else item)
            }
        }
        return items
    }

    fun clearItems(): Int {
        connection.createStatement().use { stmt ->
            return stmt.executeUpdate("DELETE FROM shopping_list")
        }
    }

    private fun getLastDescription(city: String, cutoffSeconds: Long): String {
        connection.prepareStatement(
            """
            SELECT description FROM weather_records
            WHERE LOWER(city) = LOWER(?) AND recorded_at >= ?
            ORDER BY recorded_at DESC LIMIT 1
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, city)
            ps.setLong(2, cutoffSeconds)
            val rs = ps.executeQuery()
            return if (rs.next()) rs.getString("description") else "—"
        }
    }
}
