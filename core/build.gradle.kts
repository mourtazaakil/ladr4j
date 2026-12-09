plugins {
    id("ladr4j.java-library")
    `java-test-fixtures`
}

description = "Lexically-accelerated dense retrieval on Apache Lucene: corpus, neighbor graph and retrievers."

dependencies {
    api(platform(libs.opentelemetry.bom))
    api(libs.lucene.core)
    api(libs.opentelemetry.api)
    implementation(libs.slf4j.api)

    testImplementation(libs.opentelemetry.sdk.testing)
}

// Test fixtures serve the tests of this build only: keep them out of the published POM and Gradle metadata.
val javaComponent = components["java"] as AdhocComponentWithVariants
afterEvaluate {
    listOf("Api", "Runtime", "Sources").forEach {
        javaComponent.withVariantsFromConfiguration(configurations["testFixtures${it}Elements"]) { skip() }
    }
}
