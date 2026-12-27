import SwiftUI
import UIKit

final class OrientationController {
    static var allowedMask: UIInterfaceOrientationMask = .all

    static func lock(to mask: UIInterfaceOrientationMask, preferred: UIInterfaceOrientation? = nil) {
        allowedMask = mask
        guard let windowScene = UIApplication.shared.connectedScenes
            .compactMap({ $0 as? UIWindowScene })
            .first else { return }
        if #available(iOS 16.0, *) {
            windowScene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { _ in }
            windowScene.windows.first?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
        } else if let pref = preferred {
            UIDevice.current.setValue(pref.rawValue, forKey: "orientation")
            UIViewController.attemptRotationToDeviceOrientation()
        }
    }
}

final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        supportedInterfaceOrientationsFor window: UIWindow?
    ) -> UIInterfaceOrientationMask {
        OrientationController.allowedMask
    }
}

@main
struct PulseDeckApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @StateObject private var store = AppStore()
    @StateObject private var sessionVM = SessionViewModel()
    @State private var activeProfile: SavedPcProfile?

    var body: some Scene {
        WindowGroup {
            ZStack {
                PDTheme.obsidianBg.ignoresSafeArea()
                if let profile = activeProfile {
                    RemoteStreamView(
                        vm: sessionVM,
                        store: store,
                        profile: profile,
                        onExit: {
                            sessionVM.disconnect()
                            OrientationController.lock(to: .portrait, preferred: .portrait)
                            activeProfile = nil
                        }
                    )
                    .transition(.opacity)
                } else {
                    PcHubView(
                        store: store,
                        onConnect: { resolved in
                            activeProfile = resolved
                            OrientationController.lock(to: .landscape, preferred: .landscapeRight)
                            sessionVM.startSession(profile: resolved, store: store)
                        }
                    )
                    .transition(.opacity)
                }
            }
            .preferredColorScheme(.dark)
            .onAppear {
                OrientationController.lock(to: .portrait, preferred: .portrait)
            }
        }
    }
}
