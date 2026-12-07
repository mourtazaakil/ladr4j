plugins {
    id("ladr4j.java-application")
}

description = "Command-line tool to benchmark ladr4j retrievers."

application {
    mainClass = "io.github.mourtazaakil.ladr4j.cli.Ladr4jCommand"
    applicationName = "ladr4j"
}

dependencies {
    implementation(project(":ladr4j-bench"))
    implementation(project(":ladr4j-encoder-onnx"))
    implementation(libs.jackson.databind)
    implementation(libs.picocli)
    runtimeOnly(libs.slf4j.simple)
}
