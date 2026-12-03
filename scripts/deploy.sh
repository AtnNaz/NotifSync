#!/bin/zsh
# Android ve iPhone'u AYNI sürüm numarasıyla derleyip bağlı cihazlara kurar, sonra GitHub'a gönderir.
#  - Sayaç (version.properties) bir kez artar.
#  - Android: imzalı APK, adb ile bağlı tüm Android cihazlara kurulur.
#  - iPhone: aynı Wi-Fi'da ya da kabloyla bağlıysa kurulur.
# Kullanım: scripts/deploy.sh
set -euo pipefail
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

# Her derleme GitHub'a gider. Değişiklik yoksa sadece sürüm sayacı commit'lenir.
git add -A
git commit -q -m "Derleme $VERSION" || true
git -c credential.helper= -c "credential.helper=!gh auth git-credential" push -q
echo "GitHub'a gönderildi: $VERSION"
