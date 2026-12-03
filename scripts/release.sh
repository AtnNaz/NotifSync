#!/bin/zsh
# Cihazlarda test edilmiş son sürümü (scripts/deploy.sh ile kurulan) GitHub Release olarak yayınlar.
# APK aynı numarayla yeniden derlenir; Android uygulamaları onu "Güncellemeleri kontrol et" ile bulur.
#
# Kullanım: scripts/release.sh "Sürüm notları"   (notlarda **Türkçe** / **English** başlıkları kullanılabilir)
set -euo pipefail

NOTES=${1:?Kullanım: scripts/release.sh "notlar"}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

[[ -z "$(git status --porcelain)" ]] || { echo "Önce değişiklikleri commit'leyin (scripts/deploy.sh)." >&2; exit 1; }
[[ -f android/keystore.properties ]] || { echo "android/keystore.properties yok: imzalama anahtarı gerekli." >&2; exit 1; }

VF=version.properties
VERSION="$(sed -n 's/^major=//p' $VF).$(sed -n 's/^minor=//p' $VF).$(sed -n 's/^build=//p' $VF)"
gh release view "v$VERSION" >/dev/null 2>&1 && { echo "v$VERSION zaten yayında." >&2; exit 1; }

export JAVA_HOME=${JAVA_HOME:-"/Applications/Android Studio.app/Contents/jbr/Contents/Home"}
(cd android && ./gradlew -q -PnoBump testDebugUnitTest assembleRelease)
APK="$ROOT/android/app/build/outputs/apk/release/NotifSync-$VERSION.apk"
cp android/app/build/outputs/apk/release/app-release.apk "$APK"

# Etiket deploy.sh ile oluşmuş olmalı; yoksa şimdi oluştur.
if ! git rev-parse "v$VERSION" >/dev/null 2>&1; then
  git tag -a "v$VERSION" -m "NotifSync $VERSION"
fi
# SSH anahtarı gerekmesin diye gh'nin GitHub girişi kullanılır.
git -c credential.helper= -c "credential.helper=!gh auth git-credential" push -q origin HEAD "v$VERSION"
gh release create "v$VERSION" "$APK" --title "NotifSync $VERSION" --notes "$NOTES" --verify-tag
echo "Yayınlandı: v$VERSION"
