#!/usr/bin/env bash
set -euo pipefail
root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
data="${XDG_DATA_HOME:-$HOME/.local/share}"
dest="$data/kino-gnome"
bin="$HOME/.local/bin"
apps="$data/applications"
if [[ "${1:-}" == --uninstall ]]; then
    rm -f -- "$bin/kino-gnome" "$apps/com.github.ziacik.Kino.desktop"
    rm -rf -- "$dest"
    exit 0
fi
if (($#)); then
    echo "Usage: $0 [--uninstall]" >&2
    exit 2
fi
for command in java cargo pkg-config; do
    command -v "$command" >/dev/null || { echo "Missing $command" >&2; exit 1; }
done
pkg-config --atleast-version=4.12 gtk4
pkg-config --atleast-version=1.4 libadwaita-1
pkg-config --exists mpv
"$root/gradlew" -p "$root/desktop/backend" installDist
cargo build --release --manifest-path "$root/desktop/Cargo.toml" --target-dir "$root/desktop/target"
mkdir -p "$dest" "$bin" "$apps"
rm -rf -- "$dest/backend"
cp -R "$root/desktop/backend/build/install/kino-backend" "$dest/backend"
install -m 755 "$root/desktop/target/release/kino-gnome" "$dest/kino-gnome"
cat > "$bin/kino-gnome" <<'LAUNCHER'
#!/usr/bin/env bash
set -euo pipefail
dest="${XDG_DATA_HOME:-$HOME/.local/share}/kino-gnome"
export KINO_BACKEND="$dest/backend/bin/kino-backend"
exec "$dest/kino-gnome" "$@"
LAUNCHER
chmod 755 "$bin/kino-gnome"
escaped="$bin/kino-gnome"
escaped="${escaped//\\/\\\\}"
escaped="${escaped//\"/\\\"}"
escaped="${escaped//\$/\\\$}"
escaped="${escaped//\`/\\\`}"
printf '[Desktop Entry]\nType=Application\nName=Kino\nExec="%s"\nIcon=video-x-generic\nTerminal=false\nCategories=AudioVideo;Video;\n' "$escaped" > "$apps/com.github.ziacik.Kino.desktop"
echo "Installed Kino: $bin/kino-gnome"
