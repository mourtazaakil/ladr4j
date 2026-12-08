plugins {
    id("ladr4j.java-library")
}

description = "Lexically-accelerated dense retrieval on Apache Lucene: corpus, neighbor graph and retrievers."

dependencies {
    api(platform(libs.opentelemetry.bom))
    api(libs.lucene.core)
    api(libs.opentelemetry.api)
    implementation(libs.lucene.queries)
    implementation(libs.slf4j.api)

    testImplementation(libs.opentelemetry.sdk.testing)
}
