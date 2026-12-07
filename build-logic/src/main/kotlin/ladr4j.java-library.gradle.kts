// Conventions for a published library module.

plugins {
    id("ladr4j.java-conventions")
    id("ladr4j.publishing")
    `java-library`
}

dependencies {
    // Nullness annotations are part of the API: consumers see them in signatures.
    api(catalog.library("jspecify"))
}
