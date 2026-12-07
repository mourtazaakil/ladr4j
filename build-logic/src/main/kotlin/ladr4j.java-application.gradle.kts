// Conventions for an executable module.

plugins {
    id("ladr4j.java-conventions")
    application
}

application {
    applicationDefaultJvmArgs = listOf(Ladr4jBuild.VECTOR_MODULE_OPTION)
}

dependencies {
    implementation(catalog.library("jspecify"))
}
