#!/bin/zsh
# Yeni sürüm yayınlar: sürüm numarasını artırır, imzalı APK'yı derler, etiketler, push'lar ve
# GitHub Release oluşturur. Android uygulamaları bu sürümü "Güncellemeleri kontrol et" ile bulur.
#
# Kullanım: scripts/release.sh 1.1.0 "Bu sürümdeki değişiklikler"
set -euo pipefail

VERSION=${1:?Kullanım: scripts/release.sh <sürüm> [notlar]}
NOTES=${2:-"NotifSync $VERSION"}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "Sürüm 1.2.3 biçiminde olmalı." >&2; exit 1; }
[[ -z "$(git status --porcelain)" ]] || { echo "Önce değişiklikleri commit'leyin." >&2; exit 1; }
[[ -f android/keystore.properties ]] || { echo "android/keystore.properties yok: imzalama anahtarı gerekli." >&2; exit 1; }
git rev-parse "v$VERSION" >/dev/null 2>&1 && { echo "v$VERSION zaten var." >&2; exit 1; }

GRADLE=android/app/build.gradle.kts
CODE=$(grep -E 'versionCode = [0-9]+' $GRADLE | grep -oE '[0-9]+')
CURRENT=$(grep -oE 'versionName = "[^"]+"' $GRADLE | cut -d'"' -f2)

# İlk sürüm: numara zaten ayarlıysa artırma.
if [[ "$CURRENT" != "$VERSION" ]]; then
  sed -i '' -E "s/versionCode = [0-9]+/versionCode = $((CODE + 1))/" $GRADLE
  sed -i '' -E "s/versionName = \"[^\"]+\"/versionName = \"$VERSION\"/" $GRADLE
  sed -i '' -E "s/MARKETING_VERSION: \"[^\"]+\"/MARKETING_VERSION: \"$VERSION\"/" ios/project.yml
  git commit -q -am "Sürüm $VERSION"
fi

export JAVA_HOME=${JAVA_HOME:-"/Applications/Android Studio.app/Contents/jbr/Contents/Home"}
(cd android && ./gradlew -q testDebugUnitTest assembleRelease)
APK="$ROOT/android/app/build/outputs/apk/release/NotifSync-$VERSION.apk"
cp android/app/build/outputs/apk/release/app-release.apk "$APK"

git tag -a "v$VERSION" -m "NotifSync $VERSION"
# SSH anahtarı gerekmesin diye gh'nin GitHub girişi kullanılır.
git -c credential.helper= -c "credential.helper=!gh auth git-credential" push -q origin HEAD "v$VERSION"
gh release create "v$VERSION" "$APK" --title "NotifSync $VERSION" --notes "$NOTES"
echo "Yayınlandı: v$VERSION"
