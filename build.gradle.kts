import com.gtnewhorizons.retrofuturagradle.mcp.ReobfuscatedJar

plugins {
    id("com.gtnewhorizons.gtnhconvention")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

val compileStubs = sourceSets.create("compileStubs")

dependencies {
    "compileOnly"(compileStubs.output)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.annotationProcessorPath = configurations.annotationProcessor.get()
}

tasks.withType<Test>().configureEach {
    enabled = false
}

val runConfigs = listOf(
    "runClient" to "run/client",
    "runClient17" to "run/client_new",
    "runClient21" to "run/client_new",
    "runClient25" to "run/client_new",
    "runServer" to "run/server",
    "runServer17" to "run/server_new",
    "runServer21" to "run/server_new",
    "runServer25" to "run/server_new"
)

runConfigs.forEach { (taskName, path) ->
    tasks.named<JavaExec>(taskName) {
        workingDir = file(path)
        doFirst { workingDir.mkdirs() }
    }
}

// Resolve inherited MCP members from the current classes even when a daemon cached an older patched jar.
val patchedClasses = sourceSets.named("patchedMc").map { it.output.classesDirs }
tasks.withType<ReobfuscatedJar>().configureEach {
    referenceClasspath.setFrom(patchedClasses, referenceClasspath.from.toList())
}
