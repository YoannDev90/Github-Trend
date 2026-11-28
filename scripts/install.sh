#!/usr/bin/env bash
# Install a published GitHub Trend build.
#
#   bash install.sh                     # newest preview, desktop, ~/.local
#   bash install.sh --platform android  # newest preview over adb
#   bash install.sh --uninstall
#
# Every download is verified against the release's SHA256SUMS before use.
set -euo pipefail

REPO="${GH_TREND_REPO:-YoannDev90/Github-Trend}"
API="https://api.github.com/repos/$REPO"
# Mirrors appNamespace in gradle.properties; the APK is the only place
# this script could read it from, and it has no aapt on hand.
ANDROID_PACKAGE="dev.yoann.githubtrend"

PROG=${0##*/}
PLATFORM=desktop
TAG=""
PREFIX="${HOME}/.local"
BIN_DIR=""
LOCAL_FILE=""
DOWNLOAD_ONLY=0
DEST=""
UNINSTALL=0
WITH_DEPS=0
SKIP_DEPS=0
SKIP_DESKTOP_ENTRY=0
FORCE=0
ADB="${ADB:-adb}"

die() {
	printf '%s: %s\n' "$PROG" "$*" >&2
	exit 1
}
say() { printf '%s\n' "$*"; }

usage() {
	cat <<'EOF'
Usage: install.sh [options]

  --platform desktop|android   what to install (default: desktop)
  --version TAG                release tag to install (default: newest one
                               shipping an APK, i.e. the newest rewrite build)
  --prefix DIR                 install root (default: ~/.local)
  --bin-dir DIR                where to put the launcher (default: PREFIX/bin)
  --file PATH                  install a local tarball instead of downloading
  --download-only --dest DIR   only fetch and verify into DIR
  --with-deps                  install missing system libraries with the
                               distro package manager (needs sudo)
  --skip-deps-check            do not look for missing shared libraries
  --skip-desktop-entry         do not write the .desktop file
  --force                      android: uninstall first on signature mismatch
  --uninstall                  remove a previous install
  -h, --help                   this text

Environment: GH_TREND_REPO (fork), GITHUB_TOKEN (private or draft releases),
ADB (adb binary), ANDROID_SERIAL (pick a device).
EOF
}

while [ $# -gt 0 ]; do
	case $1 in
	--platform)
		PLATFORM=${2:?--platform needs a value}
		shift 2
		;;
	--version | --tag)
		TAG=${2:?--version needs a value}
		shift 2
		;;
	--prefix)
		PREFIX=${2:?--prefix needs a value}
		shift 2
		;;
	--bin-dir)
		BIN_DIR=${2:?--bin-dir needs a value}
		shift 2
		;;
	--file)
		LOCAL_FILE=${2:?--file needs a value}
		shift 2
		;;
	--dest)
		DEST=${2:?--dest needs a value}
		shift 2
		;;
	--download-only)
		DOWNLOAD_ONLY=1
		shift
		;;
	--with-deps)
		WITH_DEPS=1
		shift
		;;
	--skip-deps-check)
		SKIP_DEPS=1
		shift
		;;
	--skip-desktop-entry)
		SKIP_DESKTOP_ENTRY=1
		shift
		;;
	--force)
		FORCE=1
		shift
		;;
	--uninstall)
		UNINSTALL=1
		shift
		;;
	-h | --help)
		usage
		exit 0
		;;
	*) die "unknown option $1 (try --help)" ;;
	esac
done

case $PLATFORM in
desktop | android) ;;
*) die "--platform must be desktop or android" ;;
esac

INSTALL_DIR="$PREFIX/opt/GithubTrend"
: "${BIN_DIR:=$PREFIX/bin}"
APPS_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/applications"
LAUNCHER="$BIN_DIR/github-trend"
DESKTOP_FILE="$APPS_DIR/github-trend.desktop"

if [ "$UNINSTALL" = 1 ]; then
	for path in "$INSTALL_DIR" "$LAUNCHER" "$DESKTOP_FILE"; do
		if [ -e "$path" ] || [ -L "$path" ]; then
			rm -rf "$path"
			say "removed $path"
		fi
	done
	say "done — data in ~/.local/share/Github_Trend was left alone"
	exit 0
fi

arch=$(uname -s)-$(uname -m)
if [ "$PLATFORM" = desktop ] && [ "$arch" != Linux-x86_64 ]; then
	die "desktop builds are published for Linux x86_64 only (this is $arch)"
fi

fetch_json() {
	if [ -n "${GITHUB_TOKEN:-}" ]; then
		curl -fsSL -H "Authorization: Bearer $GITHUB_TOKEN" "$1"
	else
		curl -fsSL "$1"
	fi
}

# The newest release carrying an APK is the newest build of this tree: the
# earlier .NET releases never shipped one, so they are skipped.
resolve_tag() {
	local url
	url=$(fetch_json "$API/releases?per_page=30" |
		grep -oE '"browser_download_url": *"[^"]*github-trend-[^"]*\.apk"' |
		head -1 | sed -E 's/.*"(https[^"]*)".*/\1/') || true
	[ -n "$url" ] || die "no release with an Android APK in $REPO"
	printf '%s' "$url" | sed -E 's|.*/download/([^/]+)/.*|\1|'
}

asset_url() {
	local release_json=$1 pattern=$2 url
	url=$(printf '%s' "$release_json" |
		grep -oE "\"browser_download_url\": *\"[^\"]*$pattern\"" |
		head -1 | sed -E 's/.*"(https[^"]*)".*/\1/') || true
	[ -n "$url" ] || die "the release has no asset matching $pattern"
	printf '%s' "$url"
}

download() {
	command -v curl >/dev/null || die "curl is required"
	curl -fL --progress-bar -o "$2" "$1" || die "download failed: $1"
}

verify_checksum() {
	local file=$1 sums=$2 name expected actual
	name=$(basename "$file")
	expected=$(awk -v n="$name" '$2 == n || $2 == "./" n { print $1 }' "$sums")
	[ -n "$expected" ] || die "SHA256SUMS has no entry for $name"
	actual=$(sha256sum "$file" | awk '{ print $1 }')
	[ "$expected" = "$actual" ] || die "checksum mismatch for $name"
	say "checksum ok  $name"
}

missing_libraries() {
	local dir=$1 lib
	for lib in "$dir/bin/GithubTrend" "$dir"/lib/app/libskiko-linux-x64.so; do
		[ -e "$lib" ] || continue
		ldd "$lib" 2>/dev/null | awk '/not found/ { print $1 }'
	done | grep -v '^libjvm\.so$' | sort -u || true
}

# lib|pacman|apt|dnf|zypper
DEPS_TABLE='libasound.so.2|alsa-lib|libasound2t64|alsa-lib|alsa-lib
libGL.so.1|libglvnd|libgl1|mesa-libGL|libGL1
libGLX.so.0|libglvnd|libglvnd0|mesa-libGL|libGLX0
libGLdispatch.so.0|libglvnd|libglvnd0|mesa-libGL|libGLdispatch0
libfontconfig.so.1|fontconfig|libfontconfig1|fontconfig|fontconfig
libfreetype.so.6|freetype2|libfreetype6|freetype|libfreetype6
libX11.so.6|libx11|libx11-6|libX11|libX11-6
libXext.so.6|libxext|libxext6|libXext|libXext6
libXi.so.6|libxi|libxi6|libXi|libXi6
libXrender.so.1|libxrender|libxrender1|libXrender|libXrender1
libXtst.so.6|libxtst|libxtst6|libXtst|libXtst6
libpng16.so.16|libpng|libpng16-16t64|libpng|libpng16-16
libexpat.so.1|expat|libexpat1|expat|libexpat1
libbrotlidec.so.1|brotli|libbrotli1|brotli|libbrotlidec1
libbz2.so.1.0|bzip2|libbz2-1.0|bzip2-libs|libbz2-1
libgcc_s.so.1|gcc-libs|libgcc-s1|libgcc|libgcc_s1
libstdc++.so.6|gcc-libs|libstdc++6|libstdc++|libstdc++6
libz.so.1|zlib|zlib1g|zlib|libz1'

package_manager() {
	local pm
	for pm in pacman apt-get dnf zypper; do
		if command -v "$pm" >/dev/null; then
			printf '%s' "$pm"
			return
		fi
	done
}

deps_column() {
	case $1 in
	pacman) printf '2' ;;
	apt-get) printf '3' ;;
	dnf) printf '4' ;;
	zypper) printf '5' ;;
	*) printf '' ;;
	esac
}

report_missing_libraries() {
	local dir=$1 missing pm column packages='' lib pkgs unknown=''
	missing=$(missing_libraries "$dir")
	[ -n "$missing" ] || return 0

	pm=$(package_manager)
	column=$(deps_column "$pm")
	while IFS= read -r lib; do
		pkgs=''
		if [ -n "$column" ]; then
			pkgs=$(printf '%s\n' "$DEPS_TABLE" |
				awk -F'|' -v n="$lib" -v c="$column" '$1 == n { print $c }')
		fi
		if [ -n "$pkgs" ]; then
			packages="$packages $pkgs"
		else
			unknown="$unknown $lib"
		fi
	done <<<"$missing"
	packages=$(printf '%s\n' "$packages" | sort -u | xargs)
	if [ -n "$unknown" ]; then say "missing, no known package:$unknown"; fi

	if [ -z "$pm" ] || [ -z "$packages" ]; then
		say "the app will most likely fail to start, missing: $(printf '%s' "$missing" | xargs)"
		return 0
	fi

	local cmd
	case $pm in
	pacman) cmd="sudo pacman -S --needed --noconfirm $packages" ;;
	apt-get) cmd="sudo apt-get install -y $packages" ;;
	dnf) cmd="sudo dnf install -y $packages" ;;
	zypper) cmd="sudo zypper install -y $packages" ;;
	esac

	if [ "$WITH_DEPS" = 1 ]; then
		say "installing missing libraries: $packages"
		$cmd || die "package installation failed, run it yourself: $cmd"
	else
		say "missing libraries: $(printf '%s' "$missing" | xargs)"
		say "install them with:"
		say "  $cmd"
		say "(or re-run with --with-deps)"
	fi
}

install_desktop() {
	local tarball=$1 tag=$2
	local staging="$INSTALL_DIR.staging"
	rm -rf "$staging"
	mkdir -p "$staging"
	tar -xzf "$tarball" -C "$staging" || die "cannot extract $tarball"
	[ -x "$staging/GithubTrend/bin/GithubTrend" ] || die "unexpected archive layout"
	rm -rf "$INSTALL_DIR"
	mkdir -p "$(dirname "$INSTALL_DIR")"
	mv "$staging/GithubTrend" "$INSTALL_DIR"
	rmdir "$staging"

	mkdir -p "$BIN_DIR"
	cat >"$LAUNCHER" <<EOF
#!/bin/sh
exec "$INSTALL_DIR/bin/GithubTrend" "\$@"
EOF
	chmod +x "$LAUNCHER"

	if [ "$SKIP_DESKTOP_ENTRY" = 0 ]; then
		local icon=""
		[ -f "$INSTALL_DIR/lib/GithubTrend.png" ] && icon="Icon=$INSTALL_DIR/lib/GithubTrend.png"
		mkdir -p "$APPS_DIR"
		{
			printf '%s\n' '[Desktop Entry]' 'Type=Application' 'Name=GitHub Trend'
			printf '%s\n' "Comment=GitHub Trending client (preview $tag)"
			printf '%s\n' "Exec=$LAUNCHER" 'Terminal=false' 'Categories=Development;'
			if [ -n "$icon" ]; then printf '%s\n' "$icon"; fi
		} >"$DESKTOP_FILE"
		if command -v update-desktop-database >/dev/null; then
			update-desktop-database "$APPS_DIR" >/dev/null 2>&1 || true
		fi
	fi

	say "installed $tag in $INSTALL_DIR"
	say "launcher: $LAUNCHER"
	case ":${PATH}:" in
	*":$BIN_DIR:"*) ;;
	*) say "note: $BIN_DIR is not in PATH, call $LAUNCHER directly" ;;
	esac

	if [ "$SKIP_DEPS" = 0 ]; then report_missing_libraries "$INSTALL_DIR"; fi
	say "data and logs: ~/.local/share/Github_Trend"
}

install_android() {
	local apk=$1 devices out
	command -v "$ADB" >/dev/null || die "$ADB not found, install Android platform-tools"
	devices=$("$ADB" devices | awk 'NR > 1 && $2 == "device" { print $1 }')
	[ -n "$devices" ] || die "no device attached (check USB debugging), or use --download-only"
	if [ -z "${ANDROID_SERIAL:-}" ] && [ "$(printf '%s\n' "$devices" | wc -l)" -gt 1 ]; then
		die "several devices attached, set ANDROID_SERIAL to one of: $(printf '%s ' $devices)"
	fi

	if out=$("$ADB" install -r "$apk" 2>&1); then
		say "$out"
		return 0
	fi

	case $out in
	*INSTALL_FAILED_UPDATE_INCOMPATIBLE* | *INSTALL_FAILED_ALREADY_EXISTS*)
		if [ "$FORCE" = 1 ]; then
			say "signature mismatch, uninstalling the previous copy first"
			"$ADB" uninstall "$ANDROID_PACKAGE" || true
			"$ADB" install -r "$apk" || die "adb install failed"
			return 0
		fi
		die "the installed app comes from another signing key:
  adb uninstall $ANDROID_PACKAGE   (this deletes its data)
  or re-run with --force"
		;;
	esac
	printf '%s\n' "$out" >&2
	die "adb install failed"
}

: "${TAG:=$(resolve_tag)}"
say "release: $TAG"

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

if [ -n "$LOCAL_FILE" ]; then
[ -f "$LOCAL_FILE" ] || die "no such file: $LOCAL_FILE"
payload_name=$(basename "$LOCAL_FILE")
payload="$tmp/$payload_name"
cp "$LOCAL_FILE" "$payload"
if [ -f "$(dirname "$LOCAL_FILE")/SHA256SUMS" ]; then
cp "$(dirname "$LOCAL_FILE")/SHA256SUMS" "$tmp/SHA256SUMS"
verify_checksum "$payload" "$tmp/SHA256SUMS"
else
say "no SHA256SUMS next to $LOCAL_FILE, skipping verification"
fi
else
release=$(fetch_json "$API/releases/tags/$TAG") ||
die "release $TAG not found in $REPO (or the API is unreachable)"
case $PLATFORM in
desktop) pattern='linux\.tar\.gz' ;;
android) pattern='android\.apk' ;;
esac
url=$(asset_url "$release" "$pattern")
payload_name=$(basename "$url")
payload="$tmp/$payload_name"
download "$url" "$payload"
download "$(asset_url "$release" 'SHA256SUMS')" "$tmp/SHA256SUMS"
verify_checksum "$payload" "$tmp/SHA256SUMS"
fi

if [ "$DOWNLOAD_ONLY" = 1 ]; then
[ -n "$DEST" ] || die "--download-only needs --dest DIR"
mkdir -p "$DEST"
cp "$payload" "$DEST/$payload_name"
if [ -f "$tmp/SHA256SUMS" ]; then cp "$tmp/SHA256SUMS" "$DEST/SHA256SUMS"; fi
say "downloaded to $DEST/$payload_name"
exit 0
fi

if [ "$PLATFORM" = desktop ]; then
install_desktop "$payload" "$TAG"
else
install_android "$payload"
fi
