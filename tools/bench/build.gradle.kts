plugins {
    id("ladr4j.java-library")
}

description = "BEIR datasets and information-retrieval metrics to evaluate and benchmark ladr4j retrievers."

dependencies {
    api(project(":ladr4j-core"))
    implementation(libs.jackson.databind)
}
