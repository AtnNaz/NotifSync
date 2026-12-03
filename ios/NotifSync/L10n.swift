import Foundation
import CoreBluetooth

/// Uygulama içi metinler. Dil kurulum ekranında ya da ayarlardan seçilir ("language": "tr" / "en").
struct Strings {
    let next, back, start, grant, granted: String
    let chooseLanguage: String
    let welcomeTitle, welcomeBody: String
    let welcomeBullets: [String]
    let deviceName, deviceNameHint: String
    let permsTitle, permsBody, permBluetooth, permNotifications, permsMissing, openSettings: String
    let doneTitle, doneBody, keepOpen: String
    let devices, devicesEmpty, devicesFooter, connected, waiting, forget, androidDevice: String
    let settings, language, syncDismiss, syncDismissHint: String
    let history, historyEmpty, clear: String
    let about, developer, version: String
    let btOn, btOff, btUnauthorized, btUnsupported, btStarting: String
    let unknownCaller, relayCalls, relayCallsHint: String
    let missedCall, callBack, reply, send, replyPlaceholder, sendFailed: String
    let batteryLow, batteryFull, ring: String
    let leftBehind, leftBehindHint, leftBehindTitle, leftBehindBody: String
    let callTitle, phoneNumber, pickContact, callVia, callFromPhone, callFromPhoneHint, noPhoneConnected, recent, close: String
    let newSms, smsMessage, sendVia, sendSms, sendSmsHint, smsSent, smsFailed: String
    let relayAlarms, relayAlarmsHint: String
    let wifiTitle, wifiRequest, wifiReceived, wifiOpenApp, wifiNoRoot, wifiNotConnected, wifiNetwork, wifiPassword, copy, copied, wifiOpenNetwork: String
    let newDeviceTitle, newDeviceBody, newDeviceNotif, approve, deny, authFailedTitle, authFailedBody, authTimeoutTitle, authTimeoutBody: String

    func bluetoothState(_ state: CBManagerState) -> String {
        switch state {
        case .poweredOn: return btOn
        case .poweredOff: return btOff
        case .unauthorized: return btUnauthorized
        case .unsupported: return btUnsupported
        default: return btStarting
        }
    }
}

enum L10n {
    static let developer = "Ali Toprak Naz"
    static let github = URL(string: "https://github.com/AtnNaz")!

    static let tr = Strings(
        next: "Devam", back: "Geri", start: "Başla", grant: "İzin ver", granted: "Verildi",
        chooseLanguage: "Dil seçin / Choose language",
        welcomeTitle: "NotifSync'e hoş geldiniz",
        welcomeBody: "Android telefon ve tabletinizdeki bildirimler Bluetooth ile bu iPhone'a gelir. Sunucu ve internet gerekmez.",
        welcomeBullets: [
            "Android cihazlarınızda NotifSync kurulu ve açık olmalı.",
            "Cihazlar uzaktayken gelen bildirimler bekletilir, yan yana gelince iletilir.",
            "iOS kısıtı nedeniyle iPhone bildirimleri Android'e gönderilemez.",
        ],
        deviceName: "Bu iPhone'un adı",
        deviceNameHint: "Android cihazlarda bu adla görünür.",
        permsTitle: "İzinler",
        permsBody: "Bildirimleri alıp gösterebilmek için iki izin gerekli:",
        permBluetooth: "Bluetooth",
        permNotifications: "Bildirimler",
        permsMissing: "Eksik izin var. Ayarlar'dan da verebilirsiniz.",
        openSettings: "Ayarları aç",
        doneTitle: "Hazır",
        doneBody: "Android cihazlarınızı yakına getirin. Her biri için çıkan eşleştirme isteğini onaylayın.",
        keepOpen: "Uygulamayı uygulama değiştiriciden kaydırıp kapatmayın; kapatırsanız arka planda bildirim gelmez.",
        devices: "Cihazlar",
        devicesEmpty: "Android cihazda NotifSync açıkken yakına getirin. İlk bağlantıda eşleştirme isteğini onaylayın.",
        devicesFooter: "Bir cihazı tamamen kaldırmak için Ayarlar › Bluetooth'tan da unutun.",
        connected: "Bağlı", waiting: "Bekleniyor", forget: "Unut", androidDevice: "Android cihaz",
        settings: "Ayarlar", language: "Dil",
        syncDismiss: "Silme senkronu",
        syncDismissHint: "Burada kaydırıp kapattığın bildirim Android'de de kalkar.",
        history: "Geçmiş", historyEmpty: "Henüz bildirim gelmedi.", clear: "Temizle",
        about: "Hakkında", developer: "Geliştirici", version: "Sürüm",
        btOn: "Bluetooth açık", btOff: "Bluetooth kapalı",
        btUnauthorized: "Bluetooth izni verilmedi (Ayarlar › NotifSync)",
        btUnsupported: "Bu cihaz BLE desteklemiyor", btStarting: "Bluetooth hazırlanıyor…",
        unknownCaller: "Bilinmeyen numara",
        relayCalls: "Aramaları göster",
        relayCallsHint: "Android telefona gelen arama burada çalar. Kabul edersen arama telefonda hoparlörden açılır.",
        missedCall: "Cevapsız arama", callBack: "Geri ara (telefondan)", reply: "Cevapla", send: "Gönder",
        replyPlaceholder: "Mesaj", sendFailed: "Gönderilemedi: Android telefon bağlı değil.",
        batteryLow: "%@: pil azaldı (%%%d)", batteryFull: "%@: şarj doldu", ring: "Çaldır",
        leftBehind: "Geride kalma uyarısı",
        leftBehindHint: "Android cihazla bağlantı 1,5 dakikadan uzun koparsa uyarır; telefonu bir yerde unutmuş olabilirsin.",
        leftBehindTitle: "%@ geride kaldı",
        leftBehindBody: "Bluetooth menzilinden çıktı. Yanına almayı unutma.",
        callTitle: "Telefondan ara", phoneNumber: "Telefon numarası", pickContact: "Kişilerden seç",
        callVia: "Arayan cihaz", callFromPhone: "Telefondan ara",
        callFromPhoneHint: "Android telefon bu numarayı arar ve hoparlöre alır.",
        noPhoneConnected: "Bağlı Android telefon yok.", recent: "Son aramalar", close: "Kapat",
        newSms: "Yeni SMS", smsMessage: "Mesaj", sendVia: "Gönderen cihaz", sendSms: "Telefondan gönder",
        sendSmsHint: "SMS, Android telefonun SIM kartından gider.",
        smsSent: "SMS gönderildi: %@", smsFailed: "SMS gönderilemedi: %@",
        relayAlarms: "Alarm ve sayaçları göster",
        relayAlarmsHint: "Android telefonda çalan alarm ya da sayaç burada sesli bildirim olarak görünür.",
        wifiTitle: "Wi‑Fi", wifiRequest: "Telefonun Wi‑Fi şifresini al",
        wifiReceived: "Wi‑Fi alındı: %@", wifiOpenApp: "Şifreyi kopyalamak için NotifSync'i açın.",
        wifiNoRoot: "%@: Wi‑Fi şifresi okunamadı (root izni yok)", wifiNotConnected: "%@ Wi‑Fi'a bağlı değil",
        wifiNetwork: "Ağ", wifiPassword: "Şifre", copy: "Kopyala", copied: "Kopyalandı", wifiOpenNetwork: "Şifresiz ağ",
        newDeviceTitle: "Yeni cihaz: %@",
        newDeviceBody: "Bu cihaz NotifSync'e bağlanmak istiyor. Onu az önce eşleştirdiysen onayla. Tanımıyorsan reddet: bildirimlerini ve aramalarını görebilir.",
        newDeviceNotif: "Onaylamak için NotifSync'i aç.",
        approve: "Onayla", deny: "Reddet",
        authFailedTitle: "%@ doğrulanamadı",
        authFailedBody: "Bu cihaz eşleştirdiğin cihaz olduğunu kanıtlayamadı; bağlantı kesildi. Telefonda NotifSync sıfırlandıysa cihazı listeden unutup yeniden ekle.",
        authTimeoutTitle: "%@ yanıt vermedi",
        authTimeoutBody: "Telefondaki NotifSync güncel değilse güncelle (Hakkında → Güncellemeleri kontrol et)."
    )

    static let en = Strings(
        next: "Next", back: "Back", start: "Start", grant: "Allow", granted: "Allowed",
        chooseLanguage: "Dil seçin / Choose language",
        welcomeTitle: "Welcome to NotifSync",
        welcomeBody: "Notifications from your Android phone and tablet arrive on this iPhone over Bluetooth. No server or internet needed.",
        welcomeBullets: [
            "NotifSync must be installed and open on your Android devices.",
            "Notifications received while devices are apart are queued and delivered when they are close again.",
            "Due to iOS restrictions, iPhone notifications cannot be sent to Android.",
        ],
        deviceName: "This iPhone's name",
        deviceNameHint: "Shown with this name on your Android devices.",
        permsTitle: "Permissions",
        permsBody: "Two permissions are needed to receive and show notifications:",
        permBluetooth: "Bluetooth",
        permNotifications: "Notifications",
        permsMissing: "Some permissions are missing. You can also grant them in Settings.",
        openSettings: "Open Settings",
        doneTitle: "All set",
        doneBody: "Bring your Android devices close. Accept the pairing request for each of them.",
        keepOpen: "Don't swipe the app away in the app switcher; if you do, notifications stop arriving in the background.",
        devices: "Devices",
        devicesEmpty: "Bring an Android device with NotifSync open close by. Accept the pairing request on first connection.",
        devicesFooter: "To remove a device completely, also forget it in Settings › Bluetooth.",
        connected: "Connected", waiting: "Waiting", forget: "Forget", androidDevice: "Android device",
        settings: "Settings", language: "Language",
        syncDismiss: "Dismiss sync",
        syncDismissHint: "A notification you swipe away here is removed on Android too.",
        history: "History", historyEmpty: "No notifications yet.", clear: "Clear",
        about: "About", developer: "Developer", version: "Version",
        btOn: "Bluetooth on", btOff: "Bluetooth off",
        btUnauthorized: "Bluetooth permission denied (Settings › NotifSync)",
        btUnsupported: "This device doesn't support BLE", btStarting: "Starting Bluetooth…",
        unknownCaller: "Unknown number",
        relayCalls: "Show calls",
        relayCallsHint: "Calls to your Android phone ring here. If you answer, the call opens on the phone's speaker.",
        missedCall: "Missed call", callBack: "Call back (from phone)", reply: "Reply", send: "Send",
        replyPlaceholder: "Message", sendFailed: "Couldn't send: the Android phone isn't connected.",
        batteryLow: "%@: battery low (%d%%)", batteryFull: "%@: fully charged", ring: "Ring",
        leftBehind: "Left-behind alert",
        leftBehindHint: "Alerts you if the Android device stays disconnected for over 1.5 minutes; you may have left it somewhere.",
        leftBehindTitle: "%@ left behind",
        leftBehindBody: "It's out of Bluetooth range. Don't forget to take it with you.",
        callTitle: "Call from phone", phoneNumber: "Phone number", pickContact: "Pick a contact",
        callVia: "Calling device", callFromPhone: "Call from phone",
        callFromPhoneHint: "The Android phone dials this number and puts it on speaker.",
        noPhoneConnected: "No Android phone connected.", recent: "Recent", close: "Close",
        newSms: "New SMS", smsMessage: "Message", sendVia: "Sending device", sendSms: "Send from phone",
        sendSmsHint: "The SMS is sent from the Android phone's SIM card.",
        smsSent: "SMS sent: %@", smsFailed: "SMS not sent: %@",
        relayAlarms: "Show alarms and timers",
        relayAlarmsHint: "An alarm or timer ringing on the Android phone shows here as a notification with sound.",
        wifiTitle: "Wi‑Fi", wifiRequest: "Get the phone's Wi‑Fi password",
        wifiReceived: "Wi‑Fi received: %@", wifiOpenApp: "Open NotifSync to copy the password.",
        wifiNoRoot: "%@: couldn't read the Wi‑Fi password (no root access)", wifiNotConnected: "%@ isn't connected to Wi‑Fi",
        wifiNetwork: "Network", wifiPassword: "Password", copy: "Copy", copied: "Copied", wifiOpenNetwork: "Open network",
        newDeviceTitle: "New device: %@",
        newDeviceBody: "This device wants to connect to NotifSync. Approve it if you just paired it. If you don't recognise it, deny: it could see your notifications and calls.",
        newDeviceNotif: "Open NotifSync to approve it.",
        approve: "Approve", deny: "Deny",
        authFailedTitle: "Couldn't verify %@",
        authFailedBody: "This device couldn't prove it is the one you paired, so it was disconnected. If NotifSync was reset on the phone, forget it in the list and add it again.",
        authTimeoutTitle: "%@ didn't respond",
        authTimeoutBody: "If NotifSync on the phone is out of date, update it (About → Check for updates)."
    )

    static func of(_ language: String) -> Strings { language == "en" ? en : tr }

    /// İlk açılışta önerilen dil: sistem Türkçe ise Türkçe, değilse İngilizce.
    static var systemDefault: String {
        Locale.preferredLanguages.first?.hasPrefix("tr") == true ? "tr" : "en"
    }

    static var appVersion: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "?"
    }
}
