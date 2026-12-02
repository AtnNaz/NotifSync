import SwiftUI
import UIKit

final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        // iOS uygulamayı Bluetooth olayı için arka planda yeniden başlatabilir;
        // central'ın burada hemen kurulması durum geri yüklemesi için gerekli.
        Notifier.shared.setup()
        BLECentral.shared.start()
        return true
    }
}

@main
struct NotifSyncApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) var appDelegate

    var body: some Scene {
        WindowGroup {
            ContentView(ble: BLECentral.shared, history: History.shared)
        }
    }
}
