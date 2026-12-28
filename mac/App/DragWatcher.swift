import AppKit

/// Notices when something is dragged towards the top of the screen, before it reaches the app. This needs no permission.
/// A drag shows as a change of the system's drag pasteboard, except for one out of the Dock.
final class DragWatcher {
    /// It came near, with what it seems to be.
    var near: () -> Void = {}
    var ended: () -> Void = {}

    private let board = NSPasteboard(name: .drag)
    private var monitor: Any?
    private var seen = 0
    private var poll: Timer?
    private var limit = 0.0, start = 0.0, isNear = false
    private static let far = 200.0
    private var release: Timer?
    /// The strip has done its work for this press of the button.
    private var asked = false
    private lazy var strip = Strip(types: Array(Self.files)) { [weak self] in self?.told($0) }

    func begin() {
        seen = board.changeCount
        // Compared with the last drag and not with the mouse going down, because the Dock changes it before that is heard.
        monitor = NSEvent.addGlobalMonitorForEvents(matching: .leftMouseDragged) { [weak self] _ in self?.moved() }
    }

    private static let files: Set<NSPasteboard.PasteboardType> = [.fileURL, .png, .tiff,
        .init("com.apple.pasteboard.promised-file-url"), .init("com.apple.pasteboard.promised-file-content-type"), .init("com.apple.NSFilePromiseItemMetaData"), .init("NSFilenamesPboardType"), .init("NSPromiseContentsPboardType")]
    private static let words: Set<NSPasteboard.PasteboardType> = [.string, .URL, .init("NSStringPboardType"), .init("public.url")]

    private func moved() {
        guard poll == nil else { return }
        guard board.changeCount != seen else { return unsaid() }
        strip.orderOut(nil)
        seen = board.changeCount
        let types = Set(board.types ?? [])
        // Tabs and selected text are often dragged near the top for other reasons, so they have to come closer.
        if !types.isDisjoint(with: Self.files) { limit = Self.far } else if !types.isDisjoint(with: Self.words) { limit = 40 } else { return }
        isNear = false
        start = fromTop() ?? .infinity
        follow()
    }

    /// Mouse events can stop while another app drags, so ask where the pointer is instead.
    private func follow() {
        let next = Timer(timeInterval: 0.03, repeats: true) { [weak self] _ in self?.look() }
        RunLoop.main.add(next, forMode: .common)
        poll = next
    }

    // The Dock does not use the pasteboard that everybody can look at. Most of the time nothing is dragged at all, only a window or a selection.
    // A window that could take the drop is told what it is, so near the top there is one for as long as the button is down.

    private func unsaid() {
        guard let distance = fromTop() else { return }
        if release == nil {
            start = distance
            let next = Timer(timeInterval: 0.1, repeats: true) { [weak self] _ in
                guard let self, NSEvent.pressedMouseButtons & 1 == 0 else { return }
                self.release?.invalidate()
                self.release = nil
                self.asked = false
                self.strip.orderOut(nil)
            }
            RunLoop.main.add(next, forMode: .common)
            release = next
        }
        guard !strip.isVisible, !asked, distance <= Self.far, start > Self.far || distance <= max(start - 60, 12) else { return }
        guard let screen = NSScreen.screens.first(where: { NSMouseInRect(NSEvent.mouseLocation, $0.frame, false) }) else { return }
        strip.setFrame(NSRect(x: screen.frame.minX, y: screen.frame.maxY - Self.far, width: screen.frame.width, height: Self.far), display: false)
        strip.orderFrontRegardless()
    }

    private func told(_ board: NSPasteboard) {
        // Out of the way at once, so that what is under it can take the drop.
        asked = true
        strip.orderOut(nil)
        guard poll == nil, !Set(board.types ?? []).isDisjoint(with: Self.files) else { return }
        isNear = true
        follow()
        near()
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

/// Nobody sees it. It only asks what is being dragged over it.
private final class Strip: NSPanel {
    private final class Asks: NSView {
        var told: (NSPasteboard) -> Void = { _ in }
        override func draggingEntered(_ info: NSDraggingInfo) -> NSDragOperation {
            let board = info.draggingPasteboard
            DispatchQueue.main.async { [told] in told(board) }
            return []
        }
    }

    init(types: [NSPasteboard.PasteboardType], told: @escaping (NSPasteboard) -> Void) {
        super.init(contentRect: .zero, styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: false)
        level = .popUpMenu
        isOpaque = false
        backgroundColor = NSColor.black.withAlphaComponent(0.01)
        hasShadow = false
        hidesOnDeactivate = false
        isReleasedWhenClosed = false
        // Said on purpose, or macOS lets everything through where it is clear.
        ignoresMouseEvents = false
        collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .stationary, .ignoresCycle]
        let asks = Asks()
        asks.told = told
        asks.registerForDraggedTypes(types)
        contentView = asks
    }
}
