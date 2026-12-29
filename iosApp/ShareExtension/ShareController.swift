import UIKit
import UniformTypeIdentifiers

final class ShareController: UIViewController {
    private let status = UILabel()
    private let done = UIButton(type: .system)

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        status.text = "Importing video…"
        status.numberOfLines = 0
        status.textAlignment = .center
        done.setTitle("Done", for: .normal)
        done.isEnabled = false
        done.addTarget(self, action: #selector(finish), for: .touchUpInside)
        let stack = UIStackView(arrangedSubviews: [status, done])
        stack.axis = .vertical
        stack.spacing = 16
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        NSLayoutConstraint.activate([
            stack.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 24),
            stack.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -24),
            stack.centerYAnchor.constraint(equalTo: view.centerYAnchor)
        ])
        let items = extensionContext?.inputItems.compactMap { $0 as? NSExtensionItem } ?? []
        guard let provider = items.flatMap({ $0.attachments ?? [] }).first(where: {
            $0.hasItemConformingToTypeIdentifier(UTType.movie.identifier)
        }) else {
            show(false)
            return
        }
        provider.loadFileRepresentation(forTypeIdentifier: UTType.movie.identifier) { [weak self] url, _ in
            let success = url.map { Self.store($0, name: provider.suggestedName) } ?? false
            DispatchQueue.main.async { self?.show(success) }
        }
    }

    private static func store(_ url: URL, name: String?) -> Bool {
        let files = FileManager.default
        guard let group = files.containerURL(forSecurityApplicationGroupIdentifier: "group.com.amarildo.framekeep")
        else { return false }
        let inbox = group.appendingPathComponent("Inbox")
        let id = UUID().uuidString
        let staging = inbox.appendingPathComponent(".\(id)")
        let title = (name as NSString?)?.lastPathComponent ?? url.lastPathComponent
        do {
            try files.createDirectory(at: staging, withIntermediateDirectories: true)
            try files.copyItem(at: url, to: staging.appendingPathComponent(title))
            try files.moveItem(at: staging, to: inbox.appendingPathComponent(id))
            return true
        } catch {
            try? files.removeItem(at: staging)
            return false
        }
    }

    private func show(_ success: Bool) {
        status.text = success ? "Open Frame Keep to watch this video." : "Unable to import this video."
        done.isEnabled = true
    }

    @objc private func finish() {
        extensionContext?.completeRequest(returningItems: nil)
    }
}
