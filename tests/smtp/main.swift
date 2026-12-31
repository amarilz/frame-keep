import Foundation
import Shared

struct Fixture: Decodable {
    let implicit: Int
    let starttls: Int
    let token: String
    let video: Data
}

let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
let fixture = try JSONDecoder().decode(Fixture.self, from: Data(contentsOf: documents.appendingPathComponent("fixture.json")))
let vault = KeychainSettings()
if CommandLine.arguments.last == "save" {
    try vault.save(value: fixture.token)
    try Data().write(to: documents.appendingPathComponent("save"))
    exit(0)
}
let password = try vault.read()
guard password == fixture.token else { throw CocoaError(.fileReadCorruptFile) }
func waitFor(_ predicate: () -> Bool) throws {
    let deadline = Date(timeIntervalSinceNow: 45)
    while !predicate() {
        guard Date() < deadline else { throw URLError(.timedOut) }
        RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.02))
    }
}
for (mode, port) in [("implicit", fixture.implicit), ("starttls", fixture.starttls)] {
    let settings = MailSettings(gmail: false, address: "note@example.test", host: "localhost",
                                port: Int32(port), startTls: mode == "starttls",
                                username: "note@example.test", password: password)
    let directory = documents.appendingPathComponent(mode)
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    for index in 1...2 {
        let subject = "[Frame Keep] Clip \(index) · 00:00–00:01"
        let encoded = Data(subject.utf8).base64EncodedString()
            .replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "+", with: "-")
        let name = "176726227\(index)000-ios\(mode)\(index)-1000-\(encoded).mp4"
        try fixture.video.write(to: directory.appendingPathComponent(name))
    }
    try vault.save(value: settings.pack())
    final class Fixture: Transcriber {
        func transcribe(path: String) throws -> String {
            URL(fileURLWithPath: path).lastPathComponent.components(separatedBy: "-")[1].hasSuffix("1") ? "" : "Lezione di città"
        }
    }
    let queue = DeliveryQueue(directory: directory.path, vault: vault, factory: AppleSmtpFactory(), transcriber: Fixture())
    func state() -> QueueState { queue.state.value as! QueueState }
    queue.setForeground(value: true)
    try waitFor { !state().problem.isEmpty }
    guard state().clips.count == 2, state().problem == (mode == "implicit" ? "Server confirmation missing" : "Message rejected by server")
    else { throw CocoaError(.fileReadCorruptFile) }
    queue.retry()
    try waitFor { state().sent && state().clips.isEmpty }
    guard try FileManager.default.contentsOfDirectory(atPath: directory.path).isEmpty
    else { throw CocoaError(.fileWriteUnknown) }
}
try Data().write(to: documents.appendingPathComponent("send"))
