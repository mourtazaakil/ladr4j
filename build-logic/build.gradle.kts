plugins {
    `kotlin-dsl`
}

dependencies {
    implementation(libs.gradle.plugin.errorprone)
    implementation(libs.gradle.plugin.spotless)
}
