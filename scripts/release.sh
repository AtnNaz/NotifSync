#!/bin/zsh
# Yeni sürüm yayınlar: imzalı APK'yı derler (build numarası otomatik artar), sürümü commit'ler, etiketler,
# push'lar ve GitHub Release oluşturur. Android uygulamaları bu sürümü "Güncellemeleri kontrol et" ile bulur.
#
# Kullanım: scripts/release.sh "Bu sürümdeki değişiklikler"
# Yeni bir özellik grubu için önce version.properties içindeki minor'ı (ya da major'ı) elle artırın.
set -euo pipefail

NOTES=${1:?Kullanım: scripts/release.sh "notlar"}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

[[ -z "$(git status --porcelain)" ]] || { echo "Önce değişiklikleri commit'leyin." >&2; exit 1; }
[[ -f android/keystore.properties ]] || { echo "android/keystore.properties yok: imzalama anahtarı gerekli." >&2; exit 1; }

export JAVA_HOME=${JAVA_HOME:-"/Applications/Android Studio.app/Contents/jbr/Contents/Home"}
(cd android && ./gradlew -q testDebugUnitTest assembleRelease)

VF=version.properties
VERSION="$(sed -n 's/^major=//p' $VF).$(sed -n 's/^minor=//p' $VF).$(sed -n 's/^build=//p' $VF)"
git rev-parse "v$VERSION" >/dev/null 2>&1 && { echo "v$VERSION zaten var." >&2; exit 1; }

APK="$ROOT/android/app/build/outputs/apk/release/NotifSync-$VERSION.apk"
cp android/app/build/outputs/apk/release/app-release.apk "$APK"

git commit -q -m "Sürüm $VERSION" -- $VF
git tag -a "v$VERSION" -m "NotifSync $VERSION"
# SSH anahtarı gerekmesin diye gh'nin GitHub girişi kullanılır.
git -c credential.helper= -c "credential.helper=!gh auth git-credential" push -q origin HEAD "v$VERSION"
gh release create "v$VERSION" "$APK" --title "NotifSync $VERSION" --notes "$NOTES"
echo "Yayınlandı: v$VERSION"
