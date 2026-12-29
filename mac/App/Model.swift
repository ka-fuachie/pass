import AppKit
import Combine

/// What the popup shows, and what its buttons do. On the main thread.
final class Model: ObservableObject {
    enum Drag: Equatable { case none, near, over(String) }

    @Published private(set) var now = Link.Now()
    /// Like `now.connected`, but a short gap does not show.
    @Published private(set) var connected = false
    @Published private(set) var received: [Entry] = []
    @Published var clip: Clip?
    @Published var drag = Drag.none
    @Published var showsSettings = false
    /// When each thing that moves began to.
    private(set) var began: [String: Date] = [:]
    /// Just arrived, so it stands out.
    @Published private(set) var fresh: String?
    /// The send button was just used.
    @Published private(set) var sentClip = false
    @Published var problem: String?

    let settings = Settings()
    let icon = MenuIcon()
    /// Something needs to be seen, and the popup may be closed.
    var open: () -> Void = {}
    var isOpen: () -> Bool = { false }

    private var link: Link!
    private var history: History!
    private let notices = Notices()
    private var lost: DispatchWorkItem?
    private var clipCount = -1, emptyReads = 0
    /// The clipboard as Pass left it. Nobody wants to send back what just arrived.
    private var ours = -1

    func start() {
        let home = Place.home, settings = settings
        history = History(file: home.appendingPathComponent("received.json"))
        received = history.entries
        now = Link.Now(paired: settings.paired)
        let outbox = Outbox(saved: home.appendingPathComponent("outbox.json"))
        outbox.left = { [weak self] item, arrived in
            Kept.forget(item)
            if arrived { DispatchQueue.main.async { self?.icon.tick() } }
        }
        // Read on the link's queue, set on the main one.
        let folder = { DispatchQueue.main.sync { settings.folder } }
        let inbox = Inbox(downloads: folder, images: home.appendingPathComponent("images"))
        do {
            let identity = try Identity.loadOrCreate(in: home)
            link = Link(identity: identity, paired: settings.paired, name: { Host.current().localizedName ?? "Mac" }, inbox: inbox, outbox: outbox, hosts: Place.hosts)
        } catch {
            Log.add("Could not start: \(error.localizedDescription)")
            problem = "Pass could not make its key. " + error.localizedDescription
            return
        }
        link.events.log = { Log.add($0) }
        link.events.changed = { [weak self] in
            guard let self else { return }
            let now = self.link.now
            DispatchQueue.main.async { self.show(now) }
        }
        link.events.paired = { [weak self] with in DispatchQueue.main.async { self?.paired(with) } }
        link.events.received = { [weak self] item in
            guard let self else { return }
            let entry = self.history.add(item), all = self.history.entries
            DispatchQueue.main.async { self.arrived(entry, all) }
        }
        link.start()
    }

    /// Only for pictures of the popup.
    func pretend(_ now: Link.Now, connected: Bool, received: [Entry], clip: Clip?, fresh: String? = nil) {
        (self.now, self.connected, self.received, self.clip, self.fresh) = (now, connected, received, clip, fresh)
    }

    private func show(_ next: Link.Now) {
        let moving = next.outgoing.filter { $0.state == .sending }.map(\.id) + (next.incoming.map { [$0.id] } ?? [])
        began = Dictionary(moving.map { ($0, began[$0] ?? Date()) }, uniquingKeysWith: { first, _ in first })
        now = next
        if next.connected || next.paired == nil {
            lost?.cancel()
            lost = nil
            connected = next.connected
        } else if connected, lost == nil {
            let work = DispatchWorkItem { [weak self] in
                self?.lost = nil
                self?.connected = false
                self?.showIcon()
            }
            lost = work
            DispatchQueue.main.asyncAfter(deadline: .now() + 5, execute: work)
        }
        showIcon()
    }

    private func showIcon() {
        // Text is there before anything could move.
        let sending = now.outgoing.contains { $0.state == .sending && $0.total > 0 }
        icon.state = now.incoming != nil ? .receiving : sending ? .sending : connected ? .on : .off
    }

    private func paired(_ with: Paired?) {
        let first = settings.paired == nil && with != nil
        settings.paired = with
        if first {
            showsSettings = false
            notices.ask()
            if Place.hosts.isEmpty { settings.atLogin = true }
        }
    }

    // MARK: Arriving

    private func arrived(_ entry: Entry, _ all: [Entry]) {
        received = all
        fresh = entry.id
        DispatchQueue.main.asyncAfter(deadline: .now() + 5) { [weak self] in if self?.fresh == entry.id { self?.fresh = nil } }
        icon.tick()
        switch entry.kind {
        case "text" where settings.copyText, "image": copy(entry)
        case "link" where settings.openLinks: open(entry)
        default: break
        }
        let title = switch entry.kind {
        case "text": settings.copyText ? "Copied, ready to paste" : "Text from \(now.paired?.name ?? "your phone")"
        case "image": "Copied, ready to paste"
        case "link": settings.openLinks ? "Opened in your browser" : "Link from \(now.paired?.name ?? "your phone")"
        default: "Saved to " + settings.folder.lastPathComponent
        }
        if !isOpen() { notices.show(entry, title, sound: settings.sound) } else if settings.sound { NSSound(named: "Glass")?.play() }
    }

    /// What clicking a row does. Returns what to say about it.
    func use(_ entry: Entry) -> String {
        switch entry.kind {
        case "text", "image": copy(entry); return "Copied"
        case "link": open(entry); return "Opened"
        default:
            let there = entry.files.filter { FileManager.default.fileExists(atPath: $0.path) }
            guard !there.isEmpty else { return "Not there any more" }
            NSWorkspace.shared.activateFileViewerSelecting(there)
            return "Shown in Finder"
        }
    }

    private func copy(_ entry: Entry) {
        let board = NSPasteboard.general
        board.clearContents()
        if let text = entry.text { board.setString(text, forType: .string) }
        else if let file = entry.files.first, let image = NSImage(contentsOf: file) { board.writeObjects([image]) }
        ours = board.changeCount
        if isOpen() { readClip() }
    }

    private func open(_ entry: Entry) {
        guard let text = entry.text, isLink(text), let url = URL(string: text.trimmingCharacters(in: .whitespacesAndNewlines)) else { return }
        NSWorkspace.shared.open(url)
    }

    // MARK: Sending

    /// Only while the popup is open, because macOS may ask about it.
    func readClip() {
        let count = NSPasteboard.general.changeCount
        if count != clipCount { emptyReads = 0 } else if clip != nil || count == ours || emptyReads > 4 { return }
        clipCount = count
        guard count != ours else { return clip = nil }
        clip = Clip(.general)
        // An app empties the clipboard before it writes to it, so nothing at first does not mean that nothing comes.
        if clip == nil { emptyReads += 1 }
    }

    func sendClip() { if let clip { sendCopied(clip) } }

    private func sendCopied(_ clip: Clip) {
        sentClip = true
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.4) { [weak self] in self?.sentClip = false }
        send(clip)
    }

    /// The shortcut. It works without the popup.
    func sendClipFromAnywhere() {
        guard now.paired != nil else { return open() }
        // Also what just arrived, because the shortcut is pressed for whatever is there.
        guard let clip = Clip(.general) else { return NSSound.beep() }
        if !connected || isOpen() { open() }
        sendCopied(clip)
    }

    func send(_ clip: Clip) {
        guard link != nil, now.paired != nil else { return }
        DispatchQueue.global(qos: .userInitiated).async { [link] in
            do { if let item = try Outgoing.of(clip) { link?.send(item) } } catch { Log.add("Could not send: \(error)") }
        }
    }

    func cancel(_ id: String) { link?.cancel(id) }
    func retry(_ id: String) { link?.retry(id) }
    func openPairing() { if settings.paired == nil { link?.openPairing() } }
    func closePairing() { link?.closePairing() }

    func forget() {
        showsSettings = false
        link?.queue.async { [link] in link?.now.outgoing.forEach { link?.cancel($0.id) } }
        link?.forget()
        link?.openPairing()
    }

    func clearReceived() {
        link?.queue.async { [weak self] in
            self?.history.clear()
            DispatchQueue.main.async { self?.received = [] }
        }
    }
}

extension Model {
    /// From the Share menu: pass://send?file=/a/b&file=/c or pass://send?text=…
    func take(_ url: URL) {
        guard url.scheme == "pass", url.host == "send", let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems else { return }
        guard now.paired != nil || settings.paired != nil else { return open() }
        let files = items.filter { $0.name == "file" }.compactMap { $0.value.map { URL(fileURLWithPath: $0) } }
        Log.add("The Share menu sends \(files.isEmpty ? "text" : "\(files.count) files")")
        if !files.isEmpty { send(Clip(files: files)) } else if let clip = items.first(where: { $0.name == "text" })?.value.flatMap(Clip.init(text:)) { send(clip) } else { return }
        if !connected { open() }
    }
}
