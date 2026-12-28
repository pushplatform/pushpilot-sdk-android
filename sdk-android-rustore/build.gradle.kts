plugins {
    id("com.android.library")
    id("maven-publish")
}

group = "ru.pushplatform"
version = rootProject.file("VERSION").readText().trim()

android {
    namespace = "com.pushplatform.rustore"
    compileSdk = 35
    defaultConfig {
        minSdk = 23
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    publishing { singleVariant("release") { withSourcesJar() } }
}

dependencies {
    api(project(":sdk"))
    implementation("ru.rustore.sdk:pushclient:7.6.1")
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                pom.withXml {
                    // The core project's published artifact ID differs from its Gradle path.
                    asNode().depthFirst().filterIsInstance<groovy.util.Node>()
                        .filter { it.name().toString().endsWith("artifactId") && it.text() == "sdk" }
                        .forEach { it.setValue("sdk-android") }
                }
            }
        }
        repositories {
            maven {
                name = "releaseStaging"
                url = rootProject.layout.buildDirectory.dir("maven-repository").get().asFile.toURI()
            }
        }
    }
}
// The POM records the public core coordinate, not the local :sdk path.
tasks.withType<GenerateModuleMetadata>().configureEach { enabled = false }
