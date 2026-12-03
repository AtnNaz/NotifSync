# NotifSync

> **English:** NotifSync syncs notifications between Android phones/tablets (incl. HarmonyOS 4.x) and an iPhone
> over Bluetooth Low Energy — no server, no internet. Android devices share notifications with each other and with
> the iPhone; the iPhone only receives (iOS doesn't let apps read other apps' notifications). The apps are available
> in English and Turkish. Download the Android APK from [Releases](https://github.com/AtnNaz/NotifSync/releases);
> the iOS app is built from source with Xcode.

Android telefon, HarmonyOS tablet ve iPhone arasında bildirimleri **Bluetooth Low Energy (BLE)** üzerinden senkronlar.
Sunucu yok, internet yok, bildirimler cihazlarınızdan dışarı çıkmaz.

```
 Android telefon  ◄──BLE──►  HarmonyOS tablet
        │                          │
        └────────BLE────────►  iPhone  ◄───BLE─────┘
```

- Telefon ve tablette gelen bildirimler birbirine ve iPhone'a gider.
- iPhone sadece alır: iOS, başka uygulamaların bildirimlerini okumaya izin vermez.
- Cihazlar birbirinden uzaktayken (~10 m dışı) gelen bildirimler bekletilir ve tekrar yan yana gelince iletilir
  (24 saat ya da cihaz başına 500 bildirime kadar).
- İlk bağlantıda cihazlar Bluetooth ile eşleşir. Eşleşmemiş cihazlar bildirimleri okuyamaz.
- **Silme senkronu** (isteğe bağlı, varsayılan kapalı): bir cihazda kapatılan bildirim diğerlerinden de kalkar.
- İlk açılışta kurulum ekranı; **Türkçe** ve **İngilizce** dil seçeneği.
- **Aramalar:** Gelen arama iPhone'da ve tablette çalar, kabul edince telefonda hoparlörden açılır. Cevapsız
  aramalar "Geri ara" düğmesiyle gelir. iPhone'dan ve tabletten telefon üzerinden **arama başlatılabilir**.
- **Mesajlar:** SMS, WhatsApp vb. bildirimlere iPhone ve tabletten cevap yazılır; iPhone'dan telefonun SIM'iyle
  **yeni SMS** gönderilir.
- **Pil ve Telefonumu bul:** Telefonun pili görünür, azalınca uyarır; telefon sessizdeyken bile çaldırılabilir.
- **Geride kaldı uyarısı:** Telefon Bluetooth menzilinden çıkınca iPhone uyarır.
- **Alarm ve sayaç devri:** Telefonda çalan alarm/sayaç diğer cihazlarda da çalar.
- **Wi‑Fi paylaşımı:** Telefonun bağlı olduğu Wi‑Fi'ın adı ve şifresi tablete/iPhone'a gider (telefonda root gerekir).
- Android'de uygulama içinden **güncelleme kontrolü**: GitHub Releases'taki yeni sürümü indirip kurar.
  İnternet sadece bunun için kullanılır; bildirimler internete gitmez.

Protokol ayrıntıları: [docs/protocol.md](docs/protocol.md)

## Ekran görüntüleri / Screenshots

**Android**

<p>
  <img src="docs/screenshots/android-1-language.png" width="220" alt="Android: dil seçimi">
  <img src="docs/screenshots/android-2-done.png" width="220" alt="Android: kurulum tamam">
  <img src="docs/screenshots/android-3-main.png" width="220" alt="Android: ana ekran">
</p>

**iPhone**

<p>
  <img src="docs/screenshots/ios-1-language.png" width="220" alt="iPhone: dil seçimi">
  <img src="docs/screenshots/ios-2-welcome.png" width="220" alt="iPhone: hoş geldiniz">
  <img src="docs/screenshots/ios-3-done.png" width="220" alt="iPhone: kurulum tamam">
</p>

## Android / HarmonyOS 4.x (`android/`)

### Hazır APK ile kurulum

[Releases](https://github.com/AtnNaz/NotifSync/releases) sayfasından son `NotifSync-x.y.z.apk` dosyasını indirip
cihazda açın (bilinmeyen kaynaklardan yüklemeye izin vermeniz gerekir). Sonraki sürümler için uygulamada
**Hakkında › Güncellemeleri kontrol et**'e basmanız yeterli.

### Kaynaktan derleme

Gereken: Android SDK (platform 37.2: `sdkmanager "platforms;android-37.2"`). JDK olarak Android Studio'nun JBR'si kullanılabilir.

```bash
cd android
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew testDebugUnitTest assembleDebug
```

APK: `android/app/build/outputs/apk/debug/app-debug.apk`. Geliştirme sürümünün adı "NotifSync (dev)" olur ve
Releases'tan kurulan sürümle yan yana durabilir.

Cihaza yükleme (USB hata ayıklama açık olmalı):

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Uygulama ilk açılışta dil, cihaz adı ve izinler için bir kurulum ekranı gösterir. Şu üç izin gerekli:
1. Bildirim erişimi
2. Bluetooth ve bildirim izinleri
3. Pil optimizasyonundan muaf tutma

**HarmonyOS / Huawei tablet için ek adım:** Ayarlar › Pil › Uygulama başlatma › NotifSync:
"Otomatik yönet"i kapatın; otomatik başlatma, ikincil başlatma ve arka planda çalışma seçeneklerinin üçünü de açın.
Bu yapılmazsa sistem uygulamayı arka planda kapatır.

Her cihaza bir ad verin (ör. "Telefon", "Tablet"). Diğer cihazlarda bildirimin hangi cihazdan geldiği bu adla görünür.

## iPhone (`ios/`)

Gerekenler: Xcode ve [XcodeGen](https://github.com/yonaskolb/XcodeGen) (`brew install xcodegen`).

```bash
cd ios
xcodegen generate
open NotifSync.xcodeproj
```

1. Team ID'nizi ayarlayın: `cp Local.xcconfig.example Local.xcconfig` yapın ve içine kendi Team ID'nizi yazın
   (Xcode › Settings › Accounts'ta görünür). Bu dosya git'e gitmez.
   Bundle ID başkasıyla çakışırsa `project.yml` içindeki `com.atnnaz.notifsync` değerini değiştirin.
2. iPhone'u bir kez kabloyla bağlayıp Xcode'da eşleştirin. Sonrasında aynı Wi‑Fi'dayken kablosuz kurulur.
3. Kurmak için:

   ```bash
   ./install.sh
   ```

   İlk seferde iPhone'da Ayarlar › Genel › VPN ve Cihaz Yönetimi'nden geliştiriciye güvenin.
4. Uygulama Bluetooth ve bildirim izni ister: ikisine de izin verin.

**Ücretsiz Apple hesabı:** Uygulamanın imzası 7 günde bir sona erer. Haftada bir `./install.sh` çalıştırın
(veriler silinmez).

**Önemli:** Uygulamayı uygulama değiştiriciden yukarı kaydırıp **kapatmayın**. Kapatırsanız iOS arka planda
Bluetooth'u durdurur ve uygulamayı tekrar açana kadar bildirim gelmez. Arka planda bırakmanız yeterlidir;
telefon yeniden başlasa bile iOS bağlantıyı kendisi kurar.

Testler (simülatörde):

```bash
xcodebuild test -project NotifSync.xcodeproj -scheme NotifSync \
  -destination 'platform=iOS Simulator,name=iPhone 18 Pro' CODE_SIGNING_ALLOWED=NO
```

## İlk eşleştirme

1. Telefon ve tablette NotifSync'i açın, izinleri verin.
2. Birkaç saniye içinde iki cihaz birbirini bulur ve ikisinde de **eşleştirme isteği** çıkar: onaylayın.
3. iPhone'da NotifSync'i açın. iPhone her iki Android'i de bulur ve her biri için eşleştirme ister: onaylayın.
   Ardından NotifSync **Yeni cihaz** onayı sorar: sadece kendi cihazınızsa onaylayın.
   Sonraki bağlantılarda cihazlar birbirini ortak bir anahtarla doğrular; sahte bir cihaz bildirim
   okuyamaz, SMS/arama başlatamaz ve iPhone'a sahte bildirim gönderemez (ayrıntı: `docs/protocol.md`).
4. Android'de **Test bildirimi gönder**'e basın. Bildirim diğer Android'de ve iPhone'da görünmelidir.

## İki cihaza birlikte kurulum

```bash
scripts/deploy.sh
```

Sürüm numarasını bir kez artırır, Android'i ve iPhone'u **aynı numarayla** derler. Android'i `adb` ile bağlı tüm
cihazlara, iPhone'u Wi‑Fi ya da kabloyla kurar, sonra GitHub'a gönderir.

## Yeni sürüm yayınlama

Android sürümleri `android/keystore/` altındaki anahtarla imzalanır. Anahtar ve şifresi (`android/keystore.properties`)
git'e gönderilmez. **İkisini de güvenli bir yere yedekleyin:** kaybolursa yeni sürümler eski kurulumların üzerine
yüklenemez.

```bash
scripts/release.sh "Bu sürümdeki değişiklikler"
```

Normalde gerekmez: `scripts/deploy.sh "Türkçe not" "English note"` her sürümü zaten APK'sıyla birlikte GitHub
Release olarak yayınlar. `release.sh` sadece son sürümü elle yeniden yayınlamak için.

**Sürüm numarası:** `version.properties` içinde `major.minor.build` olarak tutulur. `build` her derlemede
kendiliğinden artar (Android'de APK üreten her Gradle derlemesi, iPhone'da tek başına çalıştırılan her
`ios/install.sh`). İki uygulamanın aynı numarada kalması için `scripts/deploy.sh` kullanın. Yeni bir özellik
grubunda `minor`'ı, büyük bir değişiklikte `major`'ı elle artırın. Android uygulamaları yeni sürümü "Güncellemeleri kontrol et" ile bulur.

## Geliştirici

Ali Toprak Naz · [github.com/AtnNaz](https://github.com/AtnNaz)

## Bilinen sınırlar

- Menzil yaklaşık 10 metredir; duvarlar menzili azaltır.
- iPhone'dan Android'e bildirim gitmez (iOS kısıtı).
- Bildirimlerdeki resimler ve hızlı yanıt düğmeleri aktarılmaz, sadece başlık ve metin aktarılır.
- Uygulama filtresinden, senkronlanmasını istemediğiniz uygulamaları kapatabilirsiniz.

## Sorun giderme

- Android günlükleri: `adb logcat -s GattServer PeerClient SyncEngine BleSyncService`
- iPhone günlükleri: Xcode konsolunda `notifsync` alt sistemi.
- Cihazlar bağlanmıyorsa: Android'de NotifSync'te cihazı **Unut**'a basın, iki taraftaki Bluetooth ayarlarından da
  eşleşmeyi kaldırın ve uygulamaları yeniden açın.
