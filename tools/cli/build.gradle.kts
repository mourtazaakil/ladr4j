plugins {
    id("ladr4j.java-application")
}

description = "Command-line tool to index, search, serve over MCP and benchmark ladr4j corpora."

application {
    mainClass = "io.github.mourtazaakil.ladr4j.cli.Ladr4jCommand"
    applicationName = "ladr4j"
}

dependencies {
    implementation(project(":ladr4j-bench"))
    implementation(project(":ladr4j-encoder-onnx"))
    implementation(project(":ladr4j-mcp"))
    implementation(libs.jackson.databind)
    implementation(libs.picocli)
    runtimeOnly(libs.slf4j.simple)

    testImplementation(testFixtures(project(":ladr4j-core")))
}
