import Foundation

/// One thing on its way out.
final class Outgoing: Codable {
    enum State: String, Codable { case waiting, sending, failed }
    struct Source: Codable { let file: URL, path: String, size: Int64, folder: Bool }

    let id: String
    /// text, link, files, folder or image
    let kind: String
    let label: String
    let text: String?
    let sources: [Source]
    var state = State.waiting
    /// Why it failed: space, cancelled, gone or failed.
    var why = ""
    var done: Int64 = 0
    var count: Int { sources.filter { !$0.folder }.count }
    var total: Int64 { sources.reduce(0) { $0 + $1.size } }

    init(kind: String, label: String, text: String) {
        (id, self.kind, self.label, self.text, sources) = (UUID().uuidString, kind, label, text, [])
    }

    init(image: URL, label: String) {
        let size = (try? image.resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? 0
        (id, kind, self.label, text) = (UUID().uuidString, "image", label, nil)
        sources = [Source(file: image, path: image.lastPathComponent, size: Int64(size), folder: false)]
    }

    /// Looks through folders, so it can take a while.
    init?(files: [URL]) {
        var found: [Source] = [], names = Set<String>()
        for url in files {
            // Two files can have the same name when they come from different folders.
            var name = url.lastPathComponent, n = 1
            while !names.insert(name).inserted {
                let end = url.pathExtension
                name = url.deletingPathExtension().lastPathComponent + " (\(n))" + (end.isEmpty ? "" : "." + end)
                n += 1
            }
            found += Self.look(url, name)
        }
        guard let first = files.first, !found.isEmpty else { return nil }
        let folder = files.count == 1 && found[0].path.contains("/") || found.count == 1 && found[0].folder
        (id, kind, text, sources) = (UUID().uuidString, folder ? "folder" : "files", nil, found)
        label = files.count == 1 ? first.lastPathComponent : "\(files.count) files"
    }

    private static func look(_ url: URL, _ path: String) -> [Source] {
        let values = try? url.resourceValues(forKeys: [.isRegularFileKey, .isDirectoryKey, .fileSizeKey])
        if values?.isRegularFile == true { return [Source(file: url, path: path, size: Int64(values?.fileSize ?? 0), folder: false)] }
        guard values?.isDirectory == true else { return [] } // Links and the like are left out.
        let inside = ((try? FileManager.default.contentsOfDirectory(at: url, includingPropertiesForKeys: nil)) ?? [])
            .filter { $0.lastPathComponent != ".DS_Store" }
            .sorted { $0.lastPathComponent < $1.lastPathComponent }
            .flatMap { look($0, path + "/" + $0.lastPathComponent) }
        return inside.isEmpty ? [Source(file: url, path: path, size: 0, folder: true)] : inside
    }

    fileprivate var quick: Bool { text != nil }
}

/// What is on its way out. An item stays here until the phone says that it has it. When the connection goes, it goes back
/// to waiting and is sent again by itself. Only used on the link's queue.
final class Outbox {
    enum Reply { case go, arrived, no(String) }

    var changed: () -> Void = {}
    /// It will not be sent any more, so what was kept for it can go. The second is true when it arrived.
    var left: (Outgoing, Bool) -> Void = { _, _ in }
    /// The way to the phone, while there is one. Calls back when the message has gone out.
    var send: ((Character, Data, @escaping () -> Void) -> Void)? { didSet { send == nil ? stopped() : next() } }

    private let saved: URL
    private(set) var items: [Outgoing]
    private var text: Outgoing?, files: Outgoing?
    /// Where the files are at. Goes up with every start and stop, so that late callbacks are ignored.
    private var run = 0
    private var handle: FileHandle?
    private var told: Int64 = 0

    init(saved: URL) {
        self.saved = saved
        items = (try? JSONDecoder().decode([Outgoing].self, from: Data(contentsOf: saved))) ?? []
        for item in items where item.state == .sending { item.state = .waiting; item.done = 0 }
    }

    func add(_ item: Outgoing) { items.append(item); save(); next() }

    func retry(_ id: String) {
        guard let item = items.first(where: { $0.id == id && $0.state == .failed }) else { return }
        item.state = .waiting; item.why = ""; item.done = 0
        save(); next()
    }

    func cancel(_ id: String) {
        guard let i = items.firstIndex(where: { $0.id == id }) else { return }
        let item = items.remove(at: i)
        if files === item { send?("X", Wire.json(["id": id]), {}); endFiles() }
        if text === item { text = nil }
        save(); left(item, false); next()
    }

    func reply(_ id: String?, _ reply: Reply) {
        guard let item = [text, files].compactMap({ $0 }).first(where: { $0.id == id }) else { return }
        switch reply {
        case .go: if item === files { start(item) }; return
        case .arrived: items.removeAll { $0 === item }
        case .no(let why): item.state = .failed; item.why = why
        }
        if item === files { endFiles() } else { text = nil }
        save()
        if case .arrived = reply { left(item, true) }
        next()
    }

    private func stopped() {
        for item in items where item.state == .sending { item.state = .waiting; item.done = 0 }
        text = nil
        endFiles()
        changed()
    }

    private func next() {
        defer { changed() }
        guard let send else { return }
        // Text has its own turn, so it never waits behind a movie.
        if text == nil, let item = items.first(where: { $0.quick && $0.state == .waiting }) {
            text = item
            item.state = .sending
            send("T", Wire.json(["id": item.id, "kind": item.kind, "text": item.text]), {})
        }
        if files == nil, let item = items.first(where: { !$0.quick && $0.state == .waiting }) {
            files = item
            item.state = .sending; item.done = 0; told = 0
            send("O", Wire.json(["id": item.id, "kind": item.kind, "name": item.label, "count": item.count, "size": item.total]), {})
        }
    }

    // MARK: Files

    private func endFiles() {
        run += 1
        try? handle?.close()
        handle = nil
        files = nil
    }

    private func start(_ item: Outgoing) {
        run += 1
        file(item, 0, run)
    }

    private func failed(_ item: Outgoing) {
        send?("X", Wire.json(["id": item.id]), {})
        item.state = .failed; item.why = "gone"
        endFiles(); save(); next()
    }

    private func file(_ item: Outgoing, _ index: Int, _ run: Int) {
        guard run == self.run, let send else { return }
        guard index < item.sources.count else { return send("Z", Wire.json(["id": item.id]), {}) }
        let source = item.sources[index]
        if source.folder {
            return send("F", Wire.json(["path": source.path, "folder": true])) { [weak self] in self?.file(item, index + 1, run) }
        }
        guard let handle = try? FileHandle(forReadingFrom: source.file) else { return failed(item) }
        self.handle = handle
        send("F", Wire.json(["path": source.path, "size": source.size]), {})
        // A few pieces under way at once keep the connection busy, without reading a whole movie into memory.
        piece(item, index, run, Pieces(left: source.size))
    }

    private final class Pieces {
        var left: Int64
        var out = 0, ended = false
        init(left: Int64) { self.left = left }
    }

    private func piece(_ item: Outgoing, _ index: Int, _ run: Int, _ pieces: Pieces) {
        while run == self.run, let send, !pieces.ended, pieces.out < 4 {
            guard pieces.left > 0 else {
                pieces.ended = true
                try? handle?.close()
                handle = nil
                return send("E", Data()) { [weak self] in self?.file(item, index + 1, run) }
            }
            // The file was cut short or cannot be read any more.
            guard let data = try? handle?.read(upToCount: Int(min(pieces.left, Int64(Wire.chunk)))), !data.isEmpty else { return failed(item) }
            let size = Int64(data.count)
            pieces.left -= size
            pieces.out += 1
            send("D", data) { [weak self] in
                guard let self, run == self.run else { return }
                pieces.out -= 1
                item.done += size
                if item.done - self.told > item.total / 200 { self.told = item.done; self.changed() }
                self.piece(item, index, run, pieces)
            }
        }
    }

    private func save() { try? JSONEncoder().encode(items).write(to: saved, options: .atomic) }
}
