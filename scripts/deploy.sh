#!/bin/zsh
# Android ve iPhone'u AYNI sürüm numarasıyla derleyip bağlı cihazlara kurar, sonra GitHub'a gönderir.
#  - Sayaç (version.properties) bir kez artar.
#  - Android: imzalı APK, adb ile bağlı tüm Android cihazlara kurulur.
#  - iPhone: aynı Wi-Fi'da ya da kabloyla bağlıysa kurulur.
#  - Değişiklikler "<sürüm>: <mesaj>" olarak commit'lenir, v<sürüm> etiketiyle push'lanır.
# Kullanım: scripts/deploy.sh "Bu sürümde ne değişti"
set -euo pipefail
MSG=${1:-Derleme}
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
NOTIFSYNC_SAME_BUILD=1 ios/install.sh || echo "iPhone: kurulamadı (kilitli ya da bağlı değil)." >&2

# Her sürüm GitHub'a gider: commit + v<sürüm> etiketi.
git add -A
git commit -q -m "$VERSION: $MSG"
git tag -a "v$VERSION" -m "NotifSync $VERSION: $MSG"
git -c credential.helper= -c "credential.helper=!gh auth git-credential" push -q origin HEAD "v$VERSION"
echo "GitHub'a gönderildi: v$VERSION"
