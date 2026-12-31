import UIKit
import SwiftUI
import Shared

final class AppHost: ObservableObject {
    let platform = AppleVideo()
    let model: FrameKeep
    private var importing = false

    init() {
        var root = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        #if DEBUG
        if let testDirectory = ProcessInfo.processInfo.environment["FRAME_KEEP_TEST_DIRECTORY"] {
            root = root.appendingPathComponent(testDirectory)
        }
        #endif
        model = FrameKeep(directory: root.path, platform: platform,
                          vault: KeychainSettings(), factory: AppleSmtpFactory(), transcriber: AppleTranscriber())
        platform.model = model
        #if DEBUG
        if let fixture = ProcessInfo.processInfo.environment["FRAME_KEEP_TEST_VIDEO"] {
            let url = root.deletingLastPathComponent().appendingPathComponent(fixture)
            model.importVideo(name: url.lastPathComponent, path: url.path) { _ in }
        }
        #endif
    }

    func importSharedVideo() {
        guard !importing else { return }
        let files = FileManager.default
        guard let shared = files.containerURL(forSecurityApplicationGroupIdentifier: "group.com.amarildo.framekeep"),
              let folders = try? files.contentsOfDirectory(at: shared.appendingPathComponent("Inbox"),
                  includingPropertiesForKeys: nil, options: .skipsHiddenFiles),
              let folder = folders.sorted(by: { $0.lastPathComponent < $1.lastPathComponent }).first,
              let file = try? files.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil).first
        else { return }
        importing = true
        model.importVideo(name: file.lastPathComponent, path: file.path) { [weak self] success in
            self?.importing = false
            if success.boolValue { try? files.removeItem(at: folder) }
        }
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
    @Environment(\.scenePhase) private var phase

    var body: some View {
        ComposeView(host: host).ignoresSafeArea()
            .preferredColorScheme(.dark)
            .onChange(of: phase, initial: true) { _, phase in
                if phase == .active { host.importSharedVideo() }
            }
    }
}
