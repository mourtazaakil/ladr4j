plugins {
    id("ladr4j.java-library")
}

description = "Spring AI integration: a DocumentRetriever backed by ladr4j retrievers, an Encoder backed by an EmbeddingModel, and Spring Boot auto-configuration."

dependencies {
    api(project(":ladr4j-core"))
    api(platform(libs.spring.ai.bom))
    api(libs.spring.ai.rag)

    // Spring Boot is optional: the adapters work in any Spring application, the auto-configuration needs Boot.
    // Its BOM is therefore not exported to consumers, who bring their own Boot version.
    compileOnly(platform(libs.spring.boot.dependencies))
    compileOnly(libs.spring.boot.autoconfigure)

    testImplementation(platform(libs.spring.boot.dependencies))
    testImplementation(libs.spring.boot.autoconfigure)
    testImplementation(libs.spring.boot.test)
    testImplementation(libs.opentelemetry.sdk.testing)
    testImplementation(testFixtures(project(":ladr4j-core")))
}
