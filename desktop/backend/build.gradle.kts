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
            prefix + "catalog/**",
            prefix + "watch/WatchProgressRepository.kt",
            prefix + "watch/WatchProgressJson.kt",
            prefix + "search/**",
            prefix + "playback/**",
            prefix + "subtitle/**",
            prefix + "torrent/TorrServerRuntimePort.kt",
            prefix + "torrent/TorrServerRuntime.kt",
            prefix + "torrent/TorrServerProcess.kt",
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
        kotlin.include(prefix + "catalog/**", prefix + "search/**", prefix + "playback/**", prefix + "subtitle/**", prefix + "watch/**", prefix + "torrent/TorrServerTorrentStreamerTest.kt", prefix + "torrent/TorrServerClientTest.kt", prefix + "torrent/TorrServerStartupPollingTest.kt", prefix + "torrent/TorrServerProcessTest.kt")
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
