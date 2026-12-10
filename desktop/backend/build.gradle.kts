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
            prefix + "playback/**",
            prefix + "subtitle/**",
            prefix + "torrent/TorrServerRuntimePort.kt",
            prefix + "torrent/TorrServerTorrentStreamer.kt",
            prefix + "torrent/TorrentStreamer.kt",
            prefix + "torrent/TorrentSource.kt",
            prefix + "torrent/TorrServerClient.kt",
            prefix + "torrent/TorrentStartupStats.kt",
        )
    }
    sourceSets.named("test") {
        kotlin.srcDir("../../app/src/test/java")
        val prefix = "sk/ziacik/androidstreamplayer/"
        kotlin.include(prefix + "playback/**", prefix + "subtitle/**", prefix + "torrent/TorrServerTorrentStreamerTest.kt")
    }
}
dependencies {
    implementation(libs.okhttp)
    implementation(libs.json.jvm)
    implementation(libs.jsoup)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:" + libs.versions.coroutines.get())
}
application {
    mainClass.set("sk.ziacik.androidstreamplayer.desktop.MainKt")
}
