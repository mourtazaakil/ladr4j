plugins {
    id("ladr4j.java-platform")
}

description = "Bill of materials that aligns the versions of all ladr4j modules."

dependencies {
    constraints {
        api(project(":ladr4j-bench"))
        api(project(":ladr4j-core"))
        api(project(":ladr4j-encoder-onnx"))
        api(project(":ladr4j-langchain4j"))
        api(project(":ladr4j-mcp"))
        api(project(":ladr4j-spring-ai"))
    }
}
