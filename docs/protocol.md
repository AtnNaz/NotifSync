# NotifSync BLE Protokolü (v1)

## Roller
- **Android (telefon, tablet):** Her zaman GATT server (peripheral) olarak reklam yapar.
  İki Android arasında `deviceId`'si sözlük sırasına göre **küçük** olan, büyük olana central olarak bağlanır.
- **iPhone:** Sadece central. Bulduğu her Android'e bağlanır, sadece bildirim alır.

## GATT
| Ad      | UUID                                   | Özellik                         | İzin                 |
|---------|----------------------------------------|---------------------------------|----------------------|
| Servis  | `7a1e0001-5c3b-4f8e-9d2a-6b1c0e4f9a10` |                                 |                      |
| `TX`    | `7a1e0002-5c3b-4f8e-9d2a-6b1c0e4f9a10` | notify (peripheral → central)   | şifreli (CCCD dahil) |
| `RX`    | `7a1e0003-5c3b-4f8e-9d2a-6b1c0e4f9a10` | write, write without response   | şifreli              |
| `INFO`  | `7a1e0004-5c3b-4f8e-9d2a-6b1c0e4f9a10` | read                            | açık                 |

- TX'in CCCD'si şifreli olduğu için ilk abonelikte işletim sistemi **eşleştirme (pairing)** ister.
  Eşleşmemiş cihazlar bildirim okuyamaz ve yazamaz.
- `INFO` içeriği: `{"id":"<deviceId>","name":"<cihaz adı>","platform":"android"}`
- Reklam: servis UUID'si. Tarama yanıtında (scan response) servis verisi olarak `deviceId`'nin 8 baytı bulunur.
  Android central bunu, hangi tarafın bağlanacağına karar vermek için kullanır.
- `deviceId`: ilk açılışta üretilen 8 rastgele bayt, 16 karakter küçük harf hex.

## Çerçeve (frame)
Her GATT değeri (notify ya da write) bir çerçevedir. Sayılar big-endian'dır:

```
[msgId u32][seq u16][total u16][payload ...]
```
- Bir mesajın UTF-8 JSON baytları `(maxFrame - 8)` boyutunda parçalara bölünür.
  `maxFrame` = notify için `MTU - 3`, iOS yazmaları için `maximumWriteValueLength`.
- `msgId` her mesaj için rastgeledir. Alıcı aynı `msgId`'nin `0..total-1` parçalarını birleştirir.
  60 saniyede tamamlanmayan yarım mesajlar atılır.

## Mesajlar (JSON)
Tüm mesajlarda `v: 1` ve `type` alanı vardır.

| type      | Yön                         | Alanlar                                                          |
|-----------|-----------------------------|------------------------------------------------------------------|
| `hello`   | central → peripheral (RX)   | `src`, `name`, `platform` (`android` / `ios`)                     |
| `notif`   | kaynak → herkes             | `id`, `src`, `srcName`, `key`, `pkg`, `appName`, `title`, `text`, `ts` |
| `remove`  | kaynak → herkes             | `id`, `src`, `key`                                               |
| `dismiss` | yansıtan → kaynak           | `id`, `src` (kapatan cihaz), `key` (kaynaktaki bildirim anahtarı) |
| `ack`     | alıcı → gönderen            | `id`                                                             |
| `call`    | kaynak → bağlı herkes       | `id`, `src`, `srcName`, `key` (arama kimliği), `title` (arayan adı), `text` (numara), `state` (`ringing` / `answered` / `ended`), `ts` |
| `callaction` | alıcı → kaynak           | `id`, `src`, `key`, `action` (`answer` / `reject` / `dial`), `text` (`dial` için numara) |
| `icon`    | kaynak → alıcı              | `pkg`, `data` (base64 PNG, 96 px)                                |
| `missed`  | kaynak → herkes             | `id`, `src`, `srcName`, `key`, `title` (ad), `text` (numara), `ts` |
| `reply`   | alıcı → kaynak              | `id`, `src` (cevaplayan), `key` (kaynaktaki bildirim), `text` (cevap) |
| `battery` | kaynak → bağlı herkes       | `id`, `src`, `srcName`, `level` (%), `state` (`charging` / `discharging` / `full`), `action` (`low` / `full` uyarısı) |
| `ring`    | herhangi → hedef Android    | `id`, `src`, `srcName`, `action` (`start` / `stop`)              |
| `sms`     | iPhone → telefon            | `id`, `src`, `title` (numara), `text` (mesaj)                    |
| `smsresult` | telefon → gönderen        | `key` (sms id), `title` (numara), `state` (`sent` / `failed`)    |
| `alarm`   | kaynak → bağlı herkes       | `id`, `src`, `srcName`, `key`, `pkg`, `appName`, `title`, `text`, `state` (`start` / `stop`) |
| `wifireq` | alıcı → telefon             | `id`, `src`                                                      |
| `wifi`    | telefon → isteyen / herkes  | `title` (SSID), `text` (şifre, açık ağda yok), `state` (`ok` / `noroot` / `nowifi`) |

- `key`: kaynak cihazdaki bildirimin anahtarı. Yansıtılan bildirimin kimliği `src + "|" + key` olur.
  Aynı kimlikle gelen yeni `notif` eskisinin yerine geçer (güncelleme).
- `notif` mesajında `action: "reply"` varsa bildirim cevaplanabilir (kaynaktaki bildirimin satır içi cevap alanı var).
- `notif`, `remove`, `dismiss`, `missed` ve `reply` mesajları alınınca `ack` döndürülür. Gönderen, `ack` gelene kadar mesajı
  eş başına **outbox**'ta tutar ve yeniden bağlanınca tekrar gönderir. Outbox'taki mesajlar 24 saat sonra silinir,
  eş başına en fazla 500 mesaj tutulur.
- Alıcı, son gördüğü `src|id` çiftlerini tutar; tekrar gelen mesajı işlemez ama yine `ack` döndürür.
- `remove` ve `dismiss` sadece **silme senkronu** ayarı açıksa gönderilir (varsayılan: kapalı).

### Aramalar
- `call` ve `callaction` **kuyruğa alınmaz** ve `ack` beklemez: sadece o an bağlı cihazlara gider.
  Geç ulaşan bir "arıyor" mesajı anlamsız olacağı için bağlantı yoksa düşer.
- Aynı arama için `ringing` birden fazla gelebilir (numara ya da isim sonradan öğrenilince); alıcı mevcut arama
  ekranını günceller.
- `answer` gelen telefon aramayı açar ve hoparlöre alır; `reject` aramayı reddeder.
- `missed` kuyruğa alınır: telefon uzaktayken kaçırılan arama da sonra ulaşır. `callaction` + `dial` numarayı
  kaynak telefondan arar ve hoparlöre alır.

### Simgeler ve cevaplar
- Kaynak, bir uygulamanın simgesini her bağlantıda o uygulamanın ilk bildiriminden hemen önce bir kez gönderir
  (`icon`, kuyruğa alınmaz). Alıcı paket adına göre saklar.
- `reply`, kaynaktaki bildirimin cevap düğmesine (RemoteInput) yazılarak gönderilir. Bildirim kaynakta kapatılmışsa
  cevap gönderilemez.

### Pil ve Telefonumu bul
- `battery` kuyruğa alınmaz. Bağlantı kurulunca son durum, sonra her %5 değişimde ve şarj durumu değişince gönderilir.
  `action` sadece uyarı anında bulunur: %15'e inince `low`, şarj dolunca `full` (şarj döngüsü başına bir kez).
- `ring` kuyruğa alınmaz. Hedef Android 30 saniye alarm sesiyle en yüksek seste çalar; bildirimdeki "Durdur" ya da
  `action: "stop"` ile susar.

### SMS, alarm ve Wi‑Fi
- `sms`, `alarm`, `wifireq` ve `wifi` kuyruğa alınmaz; sadece bağlı cihazlar arasında gider.
- `sms`: telefon numarayı ve uzunluğu doğrular, SIM'den gönderir, sonucu `smsresult` ile bildirir.
- `alarm`: saat uygulamasının tam ekran alarm/sayaç bildirimi görünce `start`, kalkınca `stop`.
- `wifi`: şifre root ile `WifiConfigStore.xml`'den okunur, log'a yazılmaz; sadece eşleşmiş cihazlara gider.
- `callaction` + `dial`, iPhone'un arama ekranından da gelebilir (yeni arama başlatma).
