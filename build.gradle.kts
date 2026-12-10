plugins {
    java
}

group = "fi.alavesa"
version = "1.0.0"

// Paper publishes the 26.x API as <mc>.build.<n>-<channel>; pinned to an exact stable build so the build is reproducible.
val paperApi = "io.papermc.paper:paper-api:26.3.build.253-stable"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    // Gson, Adventure, JOML and Brigadier come with the Paper API and the HTTP client is the JDK's own: nothing is shaded.
    compileOnly(paperApi)
    // LuckPerms is a hard dependency (plugin.yml `depend`); only its API is needed to compile.
    compileOnly("net.luckperms:api:5.4")

    testImplementation(paperApi)
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    // Paper 26.3 runs on Java 25.
    options.release.set(25)
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:deprecation", "-Xlint:unchecked"))
}

tasks.processResources {
    val props = mapOf("version" to project.version)
    inputs.properties(props)
    filesMatching("plugin.yml") { expand(props) }
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("failed", "skipped") }
}

tasks.jar {
    archiveBaseName.set("SCP049")
}
