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

include(
    "ladr4j-bench",
    "ladr4j-bom",
    "ladr4j-cli",
    "ladr4j-core",
    "ladr4j-encoder-onnx",
    "ladr4j-langchain4j",
    "ladr4j-mcp",
    "ladr4j-spring-ai",
)
