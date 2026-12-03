#!/bin/zsh
# iPhone'a (kablolu ya da aynı Wi-Fi'da) derleyip kurar ve açar.
# Ücretsiz Apple hesabıyla imza 7 günde bir dolduğu için haftada bir çalıştırın.
set -e
cd "$(dirname "$0")"

DEVICE=${1:-$(xcrun devicectl list devices 2>/dev/null | awk '/physical/ && (/available/ || /connected/) {for (i=1;i<=NF;i++) if ($i ~ /^[0-9A-F]{8}-[0-9A-F]{16}$/) {print $i; exit}}')}
if [[ -z "$DEVICE" ]]; then
  echo "Bağlı iPhone bulunamadı. iPhone'un kilidi açık ve Mac ile aynı Wi-Fi'da olsun." >&2
  exit 2  # 2 = cihaz yok (derleme hatası değil)
fi

# Sürüm, Android ile ortak sayaçtan (../version.properties) gelir.
# NOTIFSYNC_SAME_BUILD=1 ise sayaç artırılmaz (scripts/deploy.sh Android ile aynı numarayı kullanır);
# yoksa her kurulumda bir artar.
VF=../version.properties
BUILD=$(sed -n 's/^build=//p' $VF)
if [[ "${NOTIFSYNC_SAME_BUILD:-0}" != 1 ]]; then
  BUILD=$(( BUILD + 1 ))
  sed -i '' -E "s/^build=[0-9]+/build=$BUILD/" $VF
fi
VERSION="$(sed -n 's/^major=//p' $VF).$(sed -n 's/^minor=//p' $VF).$BUILD"

[[ -d NotifSync.xcodeproj ]] || xcodegen generate -q
xcodebuild -project NotifSync.xcodeproj -scheme NotifSync -configuration Debug \
  -destination "id=$DEVICE" -derivedDataPath build -allowProvisioningUpdates -quiet \
  MARKETING_VERSION="$VERSION" CURRENT_PROJECT_VERSION="$BUILD" build
xcrun devicectl device install app --device "$DEVICE" build/Build/Products/Debug-iphoneos/NotifSync.app >/dev/null
BUNDLE_ID=$(/usr/libexec/PlistBuddy -c 'Print CFBundleIdentifier' build/Build/Products/Debug-iphoneos/NotifSync.app/Info.plist)
xcrun devicectl device process launch --device "$DEVICE" "$BUNDLE_ID" >/dev/null 2>&1 \
  || { echo "NotifSync $VERSION kuruldu; iPhone kilitli olduğu için açılamadı, elle açın."; exit 0; }
echo "NotifSync $VERSION iPhone'a kuruldu ve açıldı."
