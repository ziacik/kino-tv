plugins {
    kotlin("jvm") version "2.3.21"
    application
}
kotlin {
    jvmToolchain(17)
    compilerOptions { allWarningsAsErrors.set(true) }
    sourceSets.named("main") {
        kotlin.srcDir("../../app/src/main/java")
        val prefix = "sk/ziacik/androidstreamplayer/"
        kotlin.include(
            prefix + "desktop/**",
            prefix + "catalog/Movie.kt",
            prefix + "catalog/MovieCatalog.kt",
            prefix + "catalog/TmdbMovieCatalog.kt",
            prefix + "search/**",
            prefix + "torrent/TorrServerClient.kt",
            prefix + "torrent/TorrentStartupStats.kt",
        )
    }
}
dependencies {
    implementation(libs.okhttp)
    implementation(libs.json.jvm)
    implementation(libs.jsoup)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:" + libs.versions.coroutines.get())
}
application {
    mainClass.set("sk.ziacik.androidstreamplayer.desktop.MainKt")
}
