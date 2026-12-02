import SwiftUI
import UIKit

final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        // iOS uygulamayı Bluetooth olayı için arka planda yeniden başlatabilir;
        // central'ın burada hemen kurulması durum geri yüklemesi için gerekli.
        Notifier.shared.configure()
        // Kurulum bitmeden Bluetooth izni istenmesin; kurulum ekranı central'ı kendisi başlatır.
        if UserDefaults.standard.bool(forKey: "onboarded") {
            BLECentral.shared.start()
        }
        return true
    }
}

@main
struct NotifSyncApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) var appDelegate

    var body: some Scene {
        WindowGroup {
            RootView()
        }
    }
}

/// İlk açılışta kurulum ekranını, sonra ana ekranı gösterir.
struct RootView: View {
    @AppStorage("onboarded") private var onboarded = false

    var body: some View {
        if onboarded {
            ContentView(ble: BLECentral.shared, history: History.shared)
        } else {
            OnboardingView(ble: BLECentral.shared) { onboarded = true }
        }
    }
}
