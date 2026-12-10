# Kino for GNOME (development preview)

Native GTK4/libadwaita frontend with embedded libmpv via GTK GLArea, adapted from Kanálik.
The JVM helper compiles the **same Kotlin catalog, torrent providers, release parser,
browse/search/series controllers, PlaybackController, TorrServerTorrentStreamer, OpenSubtitles provider, WatchProgressRepository, WatchProgressJson, TorrServerProcess, runtime and client** as Android, with no Android SDK required.
The Android APK and release workflow are unchanged.

## Dependencies

Arch/Manjaro:

    sudo pacman -S --needed gtk4 libadwaita mpv libglvnd pkgconf rust jdk17-openjdk

On other distributions install GTK >=4.12, libadwaita >=1.4, libmpv development
files, OpenGL/EGL, a stable Rust toolchain, JDK 17+ and pkg-config.

Install a Linux TorrServer executable from the project's pinned upstream
[MatriX.150 release](https://github.com/YouROK/TorrServer/releases/tag/MatriX.150)
and place it on PATH as `TorrServer`, or specify its absolute path through
`KINO_TORRSERVER`. Verify the upstream binary before running it. The desktop
helper starts a separate localhost process on demand and enforces the same
RAM-only cache setting as Android. No Android TorrServer binary is used.

The desktop helper reads the same environment variables or Gradle properties as
the APK: TMDB_API_KEY / tmdbApiKey, SKTORRENT_USERNAME / skTorrentUsername,
SKTORRENT_PASSWORD / skTorrentPassword. It also reads optional
`~/.config/kino-gnome/config.properties` (XDG_CONFIG_HOME is honored).
Do not commit credentials; restrict the local config file to your user.
SkTorrent is optional, TMDB is required for catalog browsing. Use OPENSUBTITLES_API_KEY / opensubtitlesApiKey for the shared subtitle provider. Exact matches are selected automatically by the same PlaybackController as Android; choose another subtitle or Off from the desktop dropdown.

## Install

    ./install-desktop.sh

Launch Kino from GNOME or run `~/.local/bin/kino-gnome`.
Run the installer again after pulling changes. Uninstall with
`./install-desktop.sh --uninstall`.

## Run directly from source

    ./gradlew -p desktop/backend installDist
    KINO_BACKEND="$PWD/desktop/backend/build/install/kino-backend/bin/kino-backend" \
      cargo run --manifest-path desktop/Cargo.toml

## Scope

Trending, movie/series search, seasons, episodes, source selection, release
metadata and embedded playback are included. Pause, seek buttons, Resume and window fullscreen are available. The watch history uses the shared repository and JSON codec with a desktop file-storage adapter ($XDG_STATE_HOME/kino-gnome/watch-progress.json, or ~/.local/state/kino-gnome/watch-progress.json). This is a desktop integration preview, not a port of Compose TV UI:
poster grids, TV OSD, audio-track menu, updates, Android
focus and Media3-specific behavior are not implemented or validated by it.
