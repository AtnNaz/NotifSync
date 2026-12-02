#!/bin/zsh
# iPhone'a (kablolu ya da aynı Wi-Fi'da) derleyip kurar ve açar.
# Ücretsiz Apple hesabıyla imza 7 günde bir dolduğu için haftada bir çalıştırın.
set -e
cd "$(dirname "$0")"

DEVICE=${1:-$(xcrun devicectl list devices 2>/dev/null | awk '/physical/ && /available/ {for (i=1;i<=NF;i++) if ($i ~ /^[0-9A-F]{8}-[0-9A-F]{16}$/) {print $i; exit}}')}
if [[ -z "$DEVICE" ]]; then
  echo "Bağlı iPhone bulunamadı. iPhone'un kilidi açık ve Mac ile aynı Wi-Fi'da olsun." >&2
  exit 1
fi

[[ -d NotifSync.xcodeproj ]] || xcodegen generate -q
xcodebuild -project NotifSync.xcodeproj -scheme NotifSync -configuration Debug \
  -destination "id=$DEVICE" -derivedDataPath build -allowProvisioningUpdates -quiet build
xcrun devicectl device install app --device "$DEVICE" build/Build/Products/Debug-iphoneos/NotifSync.app >/dev/null
BUNDLE_ID=$(/usr/libexec/PlistBuddy -c 'Print CFBundleIdentifier' build/Build/Products/Debug-iphoneos/NotifSync.app/Info.plist)
xcrun devicectl device process launch --device "$DEVICE" "$BUNDLE_ID" >/dev/null
echo "NotifSync iPhone'a kuruldu ve açıldı."
