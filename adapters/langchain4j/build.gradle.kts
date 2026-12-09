plugins {
    id("ladr4j.java-library")
}

description = "LangChain4j integration: a ContentRetriever backed by ladr4j retrievers and an Encoder backed by an EmbeddingModel."

dependencies {
    api(project(":ladr4j-core"))
    api(platform(libs.langchain4j.bom))
    api(libs.langchain4j.core)
    testImplementation(testFixtures(project(":ladr4j-core")))
}
