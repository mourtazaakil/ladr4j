pluginManagement {
    includeBuild("build-logic")
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "ladr4j"

// Gradle project names, and so artifact ids, stay ladr4j-*; the directories group the modules by role.
mapOf(
    "ladr4j-core" to "core",
    "ladr4j-bom" to "bom",
    "ladr4j-encoder-onnx" to "adapters/encoder-onnx",
    "ladr4j-langchain4j" to "adapters/langchain4j",
    "ladr4j-spring-ai" to "adapters/spring-ai",
    "ladr4j-mcp" to "adapters/mcp",
    "ladr4j-cli" to "tools/cli",
    "ladr4j-bench" to "tools/bench",
).forEach { (name, directory) ->
    include(name)
    project(":$name").projectDir = file(directory)
}
