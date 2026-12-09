plugins {
    id("ladr4j.java-library")
}

description = "Model Context Protocol server that lets any MCP-capable agent search a ladr4j corpus."

dependencies {
    api(project(":ladr4j-core"))
    implementation(platform(libs.mcp.bom))
    implementation(libs.mcp)
    implementation(libs.slf4j.api)
    // The SDK annotates its types with Jackson 2 annotations that javac must resolve; they are not API.
    compileOnly(libs.jackson.annotations)

    testImplementation(libs.jackson.databind)
    testImplementation(testFixtures(project(":ladr4j-core")))
}
