import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

dependencies {
    testImplementation(libs.bundles.common)
    testImplementation(libs.tachiyomi.lib.v16)
    testImplementation(libs.junit)
}

android {
    sourceSets.named("test") {
        kotlin.directories.add("tests")
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Only the main source set contains an @Source class.
tasks.matching { it.name.startsWith("ksp") && it.name.contains("UnitTest") }.configureEach {
    enabled = false
}

keiyoushi {
    name = "NoyManga"
    versionCode = 2
    contentWarning = ContentWarning.MIXED
    libVersion = "1.6"

    source {
        name = "NoyManga"
        lang = "zh"
        baseUrl = "https://noymanga.com"
    }
}
