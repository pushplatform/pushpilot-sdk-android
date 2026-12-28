plugins {
    id("com.android.library") version "8.11.1" apply false
    id("com.android.application") version "8.11.1" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
    id("com.google.gms.google-services") version "4.4.0" apply false
}

project(":sdk") {
    group = "ru.pushplatform"
    version = rootProject.file("VERSION").readText().trim()
}

tasks.register("clean", Delete::class) {
    delete(rootProject.layout.buildDirectory)
}
