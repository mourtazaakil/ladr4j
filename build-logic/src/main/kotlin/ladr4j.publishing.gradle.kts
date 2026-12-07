// Publication to Maven Central through the Central Portal: POM, signing and coordinates of every published module.

plugins {
    id("com.vanniktech.maven.publish")
}

/** Handle of the project author, also the owner of the repository. */
val developerId = "mourtazaakil"

/** Repository that hosts the project; the POM URLs derive from it. */
val repositoryUrl = "https://github.com/$developerId/ladr4j"

mavenPublishing {
    publishToMavenCentral()

    // Signing is needed to publish a release and nowhere else, so that local builds and pull-request builds
    // need no key. The key comes from the standard in-memory Gradle properties (signingInMemoryKey,
    // signingInMemoryKeyPassword), usually supplied as ORG_GRADLE_PROJECT_* environment variables.
    if (providers.gradleProperty("signingInMemoryKey").isPresent) {
        signAllPublications()
    }

    pom {
        name = project.name
        description = provider { project.description ?: error("Module ${project.path} has no description") }
        inceptionYear = "2026"
        url = repositoryUrl
        licenses {
            license {
                name = "The Apache License, Version 2.0"
                url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
                distribution = "repo"
            }
        }
        developers {
            developer {
                id = developerId
                name = developerId
                url = "https://github.com/$developerId"
            }
        }
        scm {
            url = repositoryUrl
            connection = "scm:git:https://github.com/$developerId/ladr4j.git"
            developerConnection = "scm:git:ssh://git@github.com/$developerId/ladr4j.git"
        }
        issueManagement {
            system = "GitHub"
            url = "$repositoryUrl/issues"
        }
    }
}
