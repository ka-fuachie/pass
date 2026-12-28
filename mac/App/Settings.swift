import Combine
import Foundation
import ServiceManagement

/// Where Pass keeps its things. The checks use a folder of their own.
enum Place {
    static let home: URL = {
        let folder = ProcessInfo.processInfo.environment["PASS_HOME"].map { URL(fileURLWithPath: $0) }
            ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("Pass")
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
        return folder
    }()
    /// Only for the checks. Empty means that it looks for the phone itself.
    static let hosts = ProcessInfo.processInfo.environment["PASS_HOSTS"]?.split(separator: ",").map(String.init) ?? []
}

final class Settings: ObservableObject {
    // All optional, so that a file from before a setting existed still opens.
    private struct Stored: Codable {
        var openLinks: Bool?, copyText: Bool?, sound: Bool?
        var folder: URL?
        var paired: Paired?
    }

    private let file = Place.home.appendingPathComponent("settings.json")
    private var stored: Stored { didSet { try? JSONEncoder().encode(stored).write(to: file, options: .atomic) } }

    init() { stored = (try? JSONDecoder().decode(Stored.self, from: Data(contentsOf: Place.home.appendingPathComponent("settings.json")))) ?? Stored() }

    var openLinks: Bool { get { stored.openLinks ?? true } set { objectWillChange.send(); stored.openLinks = newValue } }
    var copyText: Bool { get { stored.copyText ?? true } set { objectWillChange.send(); stored.copyText = newValue } }
    var sound: Bool { get { stored.sound ?? false } set { objectWillChange.send(); stored.sound = newValue } }
    var paired: Paired? { get { stored.paired } set { objectWillChange.send(); stored.paired = newValue } }

    var folder: URL {
        get { stored.folder ?? FileManager.default.urls(for: .downloadsDirectory, in: .userDomainMask)[0] }
        set { objectWillChange.send(); stored.folder = newValue }
    }

    var atLogin: Bool {
        get { SMAppService.mainApp.status == .enabled }
        set {
            objectWillChange.send()
            do { if newValue { try SMAppService.mainApp.register() } else { try SMAppService.mainApp.unregister() } }
            catch { Log.add("Open at login: \(error.localizedDescription)") }
        }
    }
}

/// A few lines about the connection, to find out what went wrong. Never what was sent.
enum Log {
    private static let file: URL = {
        if ProcessInfo.processInfo.environment["PASS_HOME"] != nil { return Place.home.appendingPathComponent("log.txt") }
        return FileManager.default.urls(for: .libraryDirectory, in: .userDomainMask)[0].appendingPathComponent("Logs/Pass.log")
    }()
    private static let queue = DispatchQueue(label: "pass.log")
    private static let time: DateFormatter = { let it = DateFormatter(); it.dateFormat = "yyyy-MM-dd HH:mm:ss.SSS"; return it }()

    static func add(_ line: String) {
        let now = Date()
        queue.async {
            if ((try? FileManager.default.attributesOfItem(atPath: file.path))?[.size] as? Int ?? 0) > 1_000_000 { try? FileManager.default.removeItem(at: file) }
            if !FileManager.default.fileExists(atPath: file.path) { FileManager.default.createFile(atPath: file.path, contents: nil) }
            guard let handle = try? FileHandle(forWritingTo: file) else { return }
            handle.seekToEndOfFile()
            handle.write(Data("\(time.string(from: now))  \(line)\n".utf8))
            try? handle.close()
        }
    }
}
