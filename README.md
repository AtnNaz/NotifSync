# NotifSync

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

Protokol ayrıntıları: [docs/protocol.md](docs/protocol.md)

## Android / HarmonyOS 4.x (`android/`)

Gereken: Android SDK (platform 37.2: `sdkmanager "platforms;android-37.2"`). JDK olarak Android Studio'nun JBR'si kullanılabilir.

```bash
cd android
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew testDebugUnitTest assembleDebug
```

APK: `android/app/build/outputs/apk/debug/app-debug.apk`

Cihaza yükleme (USB hata ayıklama açık olmalı):

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Uygulamayı açınca **Kurulum** kartındaki üç maddeyi tamamlayın:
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
4. Android'de **Test bildirimi gönder**'e basın. Bildirim diğer Android'de ve iPhone'da görünmelidir.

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
