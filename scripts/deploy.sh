#!/bin/zsh
# Android ve iPhone'u AYNI sürüm numarasıyla derleyip bağlı cihazlara kurar, sonra GitHub'a gönderir.
#  - Sayaç (version.properties) bir kez artar.
#  - Android: imzalı APK, adb ile bağlı tüm Android cihazlara kurulur.
#  - iPhone: aynı Wi-Fi'da ya da kabloyla bağlıysa kurulur.
#  - Değişiklikler "<sürüm>: <mesaj>" olarak commit'lenir, v<sürüm> etiketiyle push'lanır ve APK'yla birlikte
#    GitHub Release olarak yayınlanır (Android'deki "Güncellemeleri kontrol et" Releases'a bakar).
# Kullanım: scripts/deploy.sh "Türkçe not" "English note"
set -euo pipefail
MSG=${1:-Derleme}
MSG_EN=${2:-}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

export JAVA_HOME=${JAVA_HOME:-"/Applications/Android Studio.app/Contents/jbr/Contents/Home"}
# Gradle'ın APK derlemesi sayacı bir artırır.
(cd android && ./gradlew -q testDebugUnitTest assembleRelease)
VF=version.properties
VERSION="$(sed -n 's/^major=//p' $VF).$(sed -n 's/^minor=//p' $VF).$(sed -n 's/^build=//p' $VF)"
APK=android/app/build/outputs/apk/release/app-release.apk
echo "Sürüm $VERSION"

for serial in $(adb devices | awk 'NR > 1 && $2 == "device" {print $1}'); do
  adb -s "$serial" install -r "$APK" >/dev/null && echo "Android ($serial): $VERSION kuruldu" \
    || echo "Android ($serial): kurulamadı" >&2
done

# iPhone aynı numarayı kullanır (sayacı tekrar artırmaz).
# iPhone bağlı değilse (çıkış 2) devam edilir; derleme hatasında hiçbir şey commit'lenmez ve yayınlanmaz.
set +e
NOTIFSYNC_SAME_BUILD=1 ios/install.sh
IOS_RC=$?
set -e
if [[ $IOS_RC -eq 2 ]]; then
  echo "iPhone: bağlı değil, kurulmadı." >&2
elif [[ $IOS_RC -ne 0 ]]; then
  echo "iPhone derlemesi başarısız: commit ve yayın yapılmadı." >&2
  exit 1
fi

# Her sürüm GitHub'a gider: commit + v<sürüm> etiketi + Release (APK).
git add -A
git commit -q -m "$VERSION: $MSG"
git tag -a "v$VERSION" -m "NotifSync $VERSION: $MSG"
git -c credential.helper= -c "credential.helper=!gh auth git-credential" push -q origin HEAD "v$VERSION"

NOTES="**Türkçe**
- $MSG"
[[ -n "$MSG_EN" ]] && NOTES="$NOTES

**English**
- $MSG_EN"
RELEASE_APK="$ROOT/android/app/build/outputs/apk/release/NotifSync-$VERSION.apk"
cp "$APK" "$RELEASE_APK"
gh release create "v$VERSION" "$RELEASE_APK" --title "NotifSync $VERSION" --notes "$NOTES" --verify-tag >/dev/null
echo "GitHub'a gönderildi ve yayınlandı: v$VERSION"
