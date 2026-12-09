plugins {
    id("ladr4j.java-library")
}

description = "Encoder that runs a Hugging Face sentence-embedding model locally with ONNX Runtime."

dependencies {
    api(project(":ladr4j-core"))
    implementation(libs.onnxruntime)
    implementation(libs.djl.tokenizers)
}
