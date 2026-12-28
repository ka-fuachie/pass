import AppKit

/// Notices when something is dragged towards the top of the screen, before it reaches the app. This needs no permission.
/// A drag shows as a change of the system's drag pasteboard.
final class DragWatcher {
    /// It came near, with what it seems to be.
    var near: () -> Void = {}
    var ended: () -> Void = {}

    private let board = NSPasteboard(name: .drag)
    private var monitor: Any?
    private var seen = 0
    private var poll: Timer?
    private var limit = 0.0, start = 0.0, isNear = false

    func begin() {
        seen = board.changeCount
        // Compared with the last drag and not with the mouse going down, because the Dock changes it before that is heard.
        monitor = NSEvent.addGlobalMonitorForEvents(matching: .leftMouseDragged) { [weak self] _ in self?.moved() }
    }

    private static let files: Set<NSPasteboard.PasteboardType> = [.fileURL, .png, .tiff,
        .init("com.apple.pasteboard.promised-file-url"), .init("com.apple.pasteboard.promised-file-content-type"), .init("com.apple.NSFilePromiseItemMetaData"), .init("NSFilenamesPboardType"), .init("NSPromiseContentsPboardType")]
    private static let words: Set<NSPasteboard.PasteboardType> = [.string, .URL, .init("NSStringPboardType"), .init("public.url")]

    private func moved() {
        guard poll == nil, board.changeCount != seen else { return }
        seen = board.changeCount
        let types = Set(board.types ?? [])
        // Tabs and selected text are often dragged near the top for other reasons, so they have to come closer.
        if !types.isDisjoint(with: Self.files) { limit = 200 } else if !types.isDisjoint(with: Self.words) { limit = 40 } else { return }
        isNear = false
        start = fromTop() ?? .infinity
        // Mouse events can stop while another app drags, so ask where the pointer is instead.
        let next = Timer(timeInterval: 0.03, repeats: true) { [weak self] _ in self?.look() }
        RunLoop.main.add(next, forMode: .common)
        poll = next
    }

    private func fromTop() -> Double? {
        let at = NSEvent.mouseLocation
        return NSScreen.screens.first { NSMouseInRect(at, $0.frame, false) }.map { $0.frame.maxY - at.y }
    }

    private func look() {
        guard NSEvent.pressedMouseButtons & 1 == 1 else {
            poll?.invalidate()
            poll = nil
            ended()
            return
        }
        guard !isNear, let distance = fromTop(), distance <= limit else { return }
        // What starts near the top has to go up a good way first.
        if start <= limit, distance > max(start - 60, 12) { return }
        isNear = true
        near()
    }
}
