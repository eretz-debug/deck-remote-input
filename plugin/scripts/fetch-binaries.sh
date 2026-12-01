#!/usr/bin/env bash
# Download SteamOS-compatible xclip (required) and ydotool (optional fallback)
# into the plugin's bin/ directory. At runtime the plugin also falls back to
# Decktation's bundled copies or the system PATH.
set -euo pipefail
dest="${1:-bin}"
mkdir -p "$dest"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

fetch() {  # fetch <name> <url>...
  local name="$1"; shift
  for url in "$@"; do
    if curl -fsSL --retry 3 -o "$tmp/$name.pkg.tar.zst" "$url"; then
      echo "fetched $name from $url"
      mkdir -p "$tmp/$name" && tar --zstd -xf "$tmp/$name.pkg.tar.zst" -C "$tmp/$name"
      return 0
    fi
  done
  return 1
}

if fetch xclip \
  "https://steamdeck-packages.steamos.cloud/archlinux-mirror/extra-3.8/os/x86_64/xclip-0.13-6-x86_64.pkg.tar.zst" \
  "https://archive.archlinux.org/packages/x/xclip/xclip-0.13-6-x86_64.pkg.tar.zst"; then
  install -m755 "$tmp/xclip/usr/bin/xclip" "$dest/xclip"
else
  echo "::warning::xclip download failed; the plugin will rely on Decktation's or the system xclip"
fi

if fetch ydotool \
  "https://steamdeck-packages.steamos.cloud/archlinux-mirror/extra-3.8/os/x86_64/ydotool-1%3A1.0.4-2-x86_64.pkg.tar.zst" \
  "https://archive.archlinux.org/packages/y/ydotool/ydotool-1%3A1.0.4-2-x86_64.pkg.tar.zst"; then
  install -m755 "$tmp/ydotool/usr/bin/ydotool" "$dest/ydotool"
  install -m755 "$tmp/ydotool/usr/bin/ydotoold" "$dest/ydotoold"
else
  echo "::warning::ydotool download failed; the ydotool fallback will use Decktation's copy if installed"
fi
ls -l "$dest"
