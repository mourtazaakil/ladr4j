plugins {
    `kotlin-dsl`
}

dependencies {
    implementation(libs.gradle.plugin.errorprone)
    implementation(libs.gradle.plugin.maven.publish)
    implementation(libs.gradle.plugin.spotless)
}
