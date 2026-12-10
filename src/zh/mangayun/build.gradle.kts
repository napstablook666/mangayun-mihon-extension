import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}
dependencies {
    implementation(project(":lib:randomua"))
}

keiyoushi {
    name = "MangaYun"
    versionCode = 15
    contentWarning = ContentWarning.SAFE
    libVersion = "1.6"

    source {
        name = "MangaYun"
        lang = "zh"
        baseUrl { custom("https://mangayun.com") }
    }
}
