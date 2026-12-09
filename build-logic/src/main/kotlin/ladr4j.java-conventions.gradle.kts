// Conventions shared by every Java module: compilation, static analysis, formatting, tests and coverage.

import net.ltgt.gradle.errorprone.CheckSeverity
import net.ltgt.gradle.errorprone.errorprone

plugins {
    java
    jacoco
    id("net.ltgt.errorprone")
    id("com.diffplug.spotless")
}

dependencies {
    errorprone(catalog.library("errorprone-core"))
    errorprone(catalog.library("nullaway"))

    testImplementation(platform(catalog.library("junit-bom")))
    testImplementation(catalog.library("junit-jupiter"))
    testImplementation(catalog.library("assertj-core"))
    testRuntimeOnly(catalog.library("junit-platform-launcher"))
}

tasks.withType<JavaCompile>().configureEach {
    // Compile the formatted sources: Error Prone re-reads them from disk and must see what javac parsed.
    mustRunAfter(tasks.named("spotlessApply"))
    options.release = Ladr4jBuild.JAVA_RELEASE
    options.encoding = Ladr4jBuild.ENCODING
    options.compilerArgs.addAll(
        listOf(
            // All warnings, except those raised by requiring a module that declares its name in its manifest
            // instead of a module-info (the OpenTelemetry API, for example): such a name is stable by design.
            "-Xlint:all,-requires-automatic,-requires-transitive-automatic",
            "-Werror",
            "-parameters",
            // Lets NullAway read JSpecify type-use annotations from compiled classes on Java 21.
            "-XDaddTypeAnnotationsToSymbol=true",
        )
    )
    options.errorprone {
        disableWarningsInGeneratedCode = true
        check("NullAway", CheckSeverity.ERROR)
        // Text is formatted and case-mapped for machines and for English readers, never in the user's locale.
        check("DefaultLocale", CheckSeverity.ERROR)
        option("NullAway:OnlyNullMarked", "true")
        option("NullAway:JSpecifyMode", "true")
    }
}

tasks.named<JavaCompile>("compileJava") {
    // Every public and protected element of the main code must carry well-formed Javadoc.
    options.compilerArgs.add("-Xdoclint:all/protected")
}

tasks.named<Javadoc>("javadoc") {
    (options as StandardJavadocDocletOptions).apply {
        encoding = Ladr4jBuild.ENCODING
        addBooleanOption("Xdoclint:all", true)
        addBooleanOption("Xwerror", true)
    }
}

tasks.named<Jar>("jar") {
    // Lets a module report its own version at runtime (Package.getImplementationVersion).
    manifest.attributes("Implementation-Version" to project.version)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    jvmArgs(Ladr4jBuild.VECTOR_MODULE_OPTION)
}

tasks.named<Test>("test") {
    finalizedBy(tasks.named("jacocoTestReport"))
}

tasks.named<JacocoReport>("jacocoTestReport") {
    reports {
        xml.required = true
    }
}

spotless {
    java {
        palantirJavaFormat(catalog.version("palantir-java-format"))
        licenseHeader(Ladr4jBuild.LICENSE_HEADER)
        removeUnusedImports()
        forbidWildcardImports()
        formatAnnotations()
    }
}
