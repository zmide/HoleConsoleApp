plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
    `maven-publish`
}

group = "com.tzmax.userscript"
version = providers.gradleProperty("userscriptVersion").orNull
    ?.takeIf { it.isNotBlank() } ?: "0.1.0"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    withSourcesJar()
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    implementation(libs.gson)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
            groupId = project.group.toString()
            artifactId = "userscript"
            version = project.version.toString()

            pom {
                name.set("UserScript Runtime & Engine (JVM/Kotlin)")
                description.set(
                    "Standalone, framework-agnostic JavaScript UserScript (Tampermonkey/Greasemonkey/Violentmonkey) " +
                        "parser, matcher, runtime compiler, and host bridge engine for CDP/WebView hosts."
                )
            }
        }
    }
}
