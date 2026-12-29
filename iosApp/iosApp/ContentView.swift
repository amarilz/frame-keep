import UIKit
import SwiftUI
import Shared

final class AppHost: ObservableObject {
    let platform = AppleVideo()
    let model: FrameKeep

    init() {
        let root = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        model = FrameKeep(directory: root.path, platform: platform,
                          vault: KeychainSettings(), factory: AppleSmtpFactory())
        platform.model = model
    }
}

struct ComposeView: UIViewControllerRepresentable {
    let host: AppHost

    func makeUIViewController(context: Context) -> UIViewController {
        let controller = MainViewControllerKt.MainViewController(model: host.model)
        host.platform.owner = controller
        return controller
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

struct ContentView: View {
    @StateObject private var host = AppHost()

    var body: some View {
        ComposeView(host: host).ignoresSafeArea()
    }
}
