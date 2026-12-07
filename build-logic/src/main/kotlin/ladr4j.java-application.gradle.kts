// Conventions for an executable module.

plugins {
    id("ladr4j.java-conventions")
    application
}

tasks.named<Jar>("jar") {
    // Lets the application report its own version at runtime (Package.getImplementationVersion).
    manifest.attributes("Implementation-Version" to project.version)
}

application {
    applicationDefaultJvmArgs = listOf(Ladr4jBuild.VECTOR_MODULE_OPTION)
}

dependencies {
    implementation(catalog.library("jspecify"))
}
