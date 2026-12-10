import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}
dependencies {
    implementation(project(":lib:randomua"))
    testImplementation(libs.bundles.common)
    testImplementation(libs.junit)
}

android {
    sourceSets.named("test") {
        kotlin.directories.add("tests")
    }
}

// The source processor only runs for the main source set; unit tests do not contain an @Source class.
tasks.matching { it.name.startsWith("ksp") && it.name.contains("UnitTest") }.configureEach {
    enabled = false
}

keiyoushi {
    name = "MangaYun"
    versionCode = 16
    contentWarning = ContentWarning.SAFE
    libVersion = "1.6"

    source {
        name = "MangaYun"
        lang = "zh"
        baseUrl { custom("https://mangayun.com") }
    }
}
