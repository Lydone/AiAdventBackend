val mcpVersion = "0.11.0"
val ktorVersion = "3.2.3"

plugins {
    kotlin("jvm") version "2.2.0"
    kotlin("plugin.serialization") version "2.2.0"
    application
}

application {
    mainClass.set("MainKt")
}

repositories {
    mavenCentral()
}

dependencies {
    // MCP Server SDK
    implementation("io.modelcontextprotocol:kotlin-sdk-server:$mcpVersion")

    // Ktor server (HTTP transport for MCP)
    implementation("io.ktor:ktor-server-cio:$ktorVersion")

    // Ktor client (for calling Open-Meteo API)
    implementation("io.ktor:ktor-client-cio:$ktorVersion")
    implementation("io.ktor:ktor-client-content-negotiation:$ktorVersion")
    implementation("io.ktor:ktor-serialization-kotlinx-json:$ktorVersion")

    // kotlinx-serialization
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")

    // SLF4J for logging
    implementation("org.slf4j:slf4j-simple:2.0.17")

    implementation("org.xerial:sqlite-jdbc:3.49.1.0")
}
