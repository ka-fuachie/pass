import Foundation

/// Something that arrived whole.
struct Received {
    let id: String
    /// text, link, files, folder or image
    let kind: String
    let label: String
    var text: String?
    var files: [URL] = []
    var count = 0
    var size: Int64 = 0
}

struct Progress: Equatable {
    let id: String, kind: String, label: String
    var done: Int64, total: Int64
}

struct Refused: Error { let why: String }

/// Writes what arrives. Files are written in a hidden folder next to where they will end up, and only show there under
/// their own name when all of them are complete.
final class Inbox {
    private final class Transfer {
        let id: String, kind: String, label: String, count: Int, total: Int64, target: URL, half: URL
        var paths: [String] = []
        var done: Int64 = 0, left: Int64 = 0
        var out: FileHandle?
        init(id: String, kind: String, label: String, count: Int, total: Int64, target: URL, half: URL) {
            (self.id, self.kind, self.label, self.count, self.total, self.target, self.half) = (id, kind, label, count, total, target, half)
        }
    }

    private let downloads: () -> URL
    private let images: URL
    private let files = FileManager.default
    private var current: Transfer?

    init(downloads: @escaping () -> URL, images: URL) {
        self.downloads = downloads
        self.images = images
    }

    var progress: Progress? { current.map { Progress(id: $0.id, kind: $0.kind, label: $0.label, done: $0.done, total: $0.total) } }

    func begin(_ offer: Fields) throws {
        drop()
        guard let id = offer.text("id"), id.range(of: "^[A-Za-z0-9-]{1,64}$", options: .regularExpression) != nil,
              let kind = offer.text("kind"), ["files", "folder", "image"].contains(kind) else { throw Refused(why: "failed") }
        let size = offer.number("size") ?? 0
        let target = kind == "image" ? images : downloads()
        try files.createDirectory(at: target, withIntermediateDirectories: true)
        let free = try target.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]).volumeAvailableCapacityForImportantUsage ?? 0
        // Some disks do not say, and then it is 0.
        guard size >= 0, free == 0 || size < free - 50_000_000 else { throw Refused(why: "space") }
        let half = target.appendingPathComponent(".pass-" + id)
        try? files.removeItem(at: half)
        try files.createDirectory(at: half, withIntermediateDirectories: false)
        current = Transfer(id: id, kind: kind, label: offer.text("name") ?? "Files", count: Int(offer.number("count") ?? 1), total: size, target: target, half: half)
    }

    func file(_ message: Fields) throws {
        guard let transfer = current else { return }
        let path = message.text("path") ?? ""
        let parts = path.split(separator: "/", omittingEmptySubsequences: false)
        guard !parts.contains(where: { $0.isEmpty || $0 == "." || $0 == ".." || $0.contains("\0") || $0.utf8.count > 255 }) else { throw Refused(why: "failed") }
        let url = transfer.half.appendingPathComponent(path)
        transfer.paths.append(path)
        if message["folder"] != nil { return try files.createDirectory(at: url, withIntermediateDirectories: true) }
        try files.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        guard !files.fileExists(atPath: url.path), files.createFile(atPath: url.path, contents: nil) else { throw Refused(why: "failed") }
        transfer.out = try FileHandle(forWritingTo: url)
        transfer.left = message.number("size") ?? 0
    }

    func data(_ bytes: Data) throws {
        guard let transfer = current, let out = transfer.out else { return }
        guard Int64(bytes.count) <= transfer.left else { throw Refused(why: "failed") }
        try out.write(contentsOf: bytes)
        transfer.left -= Int64(bytes.count)
        transfer.done += Int64(bytes.count)
    }

    func fileEnd() throws {
        guard let transfer = current else { return }
        try transfer.out?.close()
        transfer.out = nil
        guard transfer.left == 0 else { throw Refused(why: "failed") }
    }

    func finish(_ id: String) throws -> Received? {
        guard let transfer = current, transfer.id == id else { return nil }
        current = nil
        defer { try? files.removeItem(at: transfer.half) }
        // A folder arrives as paths that all start with its name. Loose files each get their own place.
        var names: [String] = []
        for path in transfer.paths {
            let name = String(path.prefix { $0 != "/" })
            if !names.contains(name) { names.append(name) }
        }
        let moved = try names.map { name in
            let free = Self.free(transfer.target, name)
            try files.moveItem(at: transfer.half.appendingPathComponent(name), to: free)
            return free
        }
        let label = moved.count == 1 && transfer.kind != "image" ? moved[0].lastPathComponent : transfer.label
        return Received(id: id, kind: transfer.kind, label: label, files: moved, count: transfer.count, size: transfer.done)
    }

    /// Forgets what is on its way. Returns its id, to tell the sender.
    @discardableResult func drop() -> String? {
        guard let transfer = current else { return nil }
        current = nil
        try? transfer.out?.close()
        try? files.removeItem(at: transfer.half)
        return transfer.id
    }

    /// "demo.mov", then "demo (1).mov", like a browser does.
    static func free(_ folder: URL, _ name: String) -> URL {
        let first = folder.appendingPathComponent(name)
        var isFolder: ObjCBool = false
        guard FileManager.default.fileExists(atPath: first.path, isDirectory: &isFolder) else { return first }
        let end = isFolder.boolValue ? "" : (name as NSString).pathExtension
        let stem = end.isEmpty ? name : (name as NSString).deletingPathExtension
        for n in 1... {
            let next = folder.appendingPathComponent("\(stem) (\(n))" + (end.isEmpty ? "" : "." + end))
            if !FileManager.default.fileExists(atPath: next.path) { return next }
        }
        return first
    }
}
