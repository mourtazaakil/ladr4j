// Conventions for a published library module.

plugins {
    id("ladr4j.java-conventions")
    id("ladr4j.publishing")
    `java-library`
}

// A module that cannot have a module-info (because a dependency is not a named module, so Gradle keeps it on the
// classpath) still gets a stable module name for its consumers: the root package, as module-info would declare it.
tasks.named<Jar>("jar") {
    // Lets a library report its own version at runtime (Package.getImplementationVersion).
    manifest.attributes("Implementation-Version" to project.version)
    if (!file("src/main/java/module-info.java").exists()) {
        manifest.attributes("Automatic-Module-Name" to "io.github.mourtazaakil." + project.name.replace('-', '.'))
    }
}

dependencies {
    // Nullness annotations are part of the API: consumers see them in signatures.
    api(catalog.library("jspecify"))
}
