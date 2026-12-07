// Conventions for a published library module.

plugins {
    id("ladr4j.java-conventions")
    `java-library`
}

dependencies {
    // Nullness annotations are part of the API: consumers see them in signatures.
    api(catalog.library("jspecify"))
}
