// Publication to Maven Central through the Central Portal: POM, signing and coordinates of every published module.

plugins {
    id("com.vanniktech.maven.publish")
}

/** Repository that hosts the project; the POM URLs derive from it. */
val repositoryUrl = "https://github.com/${Ladr4jBuild.DEVELOPER_ID}/ladr4j"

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
                id = Ladr4jBuild.DEVELOPER_ID
                name = Ladr4jBuild.DEVELOPER_ID
                url = "https://github.com/${Ladr4jBuild.DEVELOPER_ID}"
            }
        }
        scm {
            url = repositoryUrl
            connection = "scm:git:$repositoryUrl.git"
            developerConnection = "scm:git:ssh://git@github.com/${Ladr4jBuild.DEVELOPER_ID}/ladr4j.git"
        }
        issueManagement {
            system = "GitHub"
            url = "$repositoryUrl/issues"
        }
    }
}
