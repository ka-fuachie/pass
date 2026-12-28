import AppKit
import SwiftUI

/// Buttons work with the first click, without the popup taking over from the app in front.
private final class FirstClick<Content: View>: NSHostingView<Content> {
    override func acceptsFirstMouse(for event: NSEvent?) -> Bool { true }
}

/// The popup under the menu bar. All of it takes what is dropped.
final class PopupPanel: NSPanel {
    static let corner = 22.0
    override var canBecomeKey: Bool { true }
    /// Where the top edge and the middle are. The bottom follows from what is inside.
    var anchor = NSPoint.zero { didSet { place(frame.height) } }
    private var most: CGFloat { (screen ?? NSScreen.main).map { $0.visibleFrame.height - 20 } ?? 700 }

    init(_ model: Model) {
        super.init(contentRect: NSRect(x: 0, y: 0, width: PopupView.width, height: 300), styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: false)
        level = .popUpMenu
        isOpaque = false
        backgroundColor = .clear
        hasShadow = true
        isReleasedWhenClosed = false
        hidesOnDeactivate = false
        becomesKeyOnlyIfNeeded = true
        collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .stationary, .ignoresCycle]
        let back = DropView(model)
        let host = FirstClick(rootView: PopupView(model: model) { [weak self] height in DispatchQueue.main.async { self?.place(height) } })
        host.sizingOptions = []
        back.show(host)
        contentView = back
    }

    private func place(_ height: CGFloat) {
        let height = min(max(height, 60), most)
        setFrame(NSRect(x: anchor.x - PopupView.width / 2, y: anchor.y - height, width: PopupView.width, height: height), display: true)
        invalidateShadow()
    }
}

extension NSView {
    /// Puts another one in it, as large as this one.
    fileprivate func fill(with view: NSView) {
        view.translatesAutoresizingMaskIntoConstraints = false
        addSubview(view)
        NSLayoutConstraint.activate([view.topAnchor.constraint(equalTo: topAnchor), view.leadingAnchor.constraint(equalTo: leadingAnchor),
                                     view.trailingAnchor.constraint(equalTo: trailingAnchor), view.bottomAnchor.constraint(equalTo: bottomAnchor)])
    }
}

/// The glass behind the popup, and what takes drops for all of it.
private final class DropView: NSView {
    private let model: Model
    private let promises = OperationQueue()

    init(_ model: Model) {
        self.model = model
        super.init(frame: .zero)
        registerForDraggedTypes([.fileURL, .URL, .string, .png, .tiff] + NSFilePromiseReceiver.readableDraggedTypes.map { NSPasteboard.PasteboardType($0) })
    }
    required init?(coder: NSCoder) { nil }

    /// The same glass as the menus of macOS. Before macOS 26 there was none, only a blur.
    func show(_ content: NSView) {
        #if compiler(>=6.2)
        if #available(macOS 26, *) {
            let glass = NSGlassEffectView()
            glass.cornerRadius = PopupPanel.corner
            glass.contentView = content
            // Without this, the shadow of the window has square corners on macOS 27.
            wantsLayer = true
            layer?.cornerRadius = PopupPanel.corner
            layer?.cornerCurve = .continuous
            layer?.masksToBounds = true
            return fill(with: glass)
        }
        #endif
        let blur = NSVisualEffectView()
        blur.material = .popover
        blur.state = .active
        blur.blendingMode = .behindWindow
        blur.wantsLayer = true
        blur.layer?.cornerRadius = PopupPanel.corner
        blur.layer?.cornerCurve = .continuous
        blur.layer?.masksToBounds = true
        fill(with: blur)
        blur.fill(with: content)
    }

    /// What the popup says while something hangs over it.
    private func name(_ info: NSDraggingInfo) -> String? {
        let board = info.draggingPasteboard
        if let urls = board.readObjects(forClasses: [NSURL.self], options: [.urlReadingFileURLsOnly: true]) as? [URL], !urls.isEmpty { return Clip(files: urls).label }
        if let waiting = board.readObjects(forClasses: [NSFilePromiseReceiver.self]) as? [NSFilePromiseReceiver], !waiting.isEmpty { return waiting.count == 1 ? "Image" : "\(waiting.count) files" }
        return Clip(board)?.label
    }

    override func draggingEntered(_ info: NSDraggingInfo) -> NSDragOperation {
        guard model.now.paired != nil, let name = name(info) else { return [] }
        model.drag = .over(name)
        return .copy
    }
    override func draggingUpdated(_ info: NSDraggingInfo) -> NSDragOperation { if case .over = model.drag { .copy } else { [] } }
    override func draggingExited(_ info: NSDraggingInfo?) { if case .over = model.drag { model.drag = .near } }

    override func performDragOperation(_ info: NSDraggingInfo) -> Bool {
        let board = info.draggingPasteboard
        model.drag = .none
        if let urls = board.readObjects(forClasses: [NSURL.self], options: [.urlReadingFileURLsOnly: true]) as? [URL], !urls.isEmpty {
            model.send(Clip(files: urls))
            return true
        }
        // Pictures from web pages are only made once somebody takes them.
        if let waiting = board.readObjects(forClasses: [NSFilePromiseReceiver.self]) as? [NSFilePromiseReceiver], !waiting.isEmpty, let folder = try? Kept.folder() {
            let backup = Clip(board)
            for one in waiting {
                one.receivePromisedFiles(atDestination: folder, options: [:], operationQueue: promises) { [weak self] url, error in
                    DispatchQueue.main.async {
                        if error == nil { self?.model.send(Clip(files: [url])) }
                        else { Log.add("The dragged file did not come: \(error!.localizedDescription)"); if let backup { self?.model.send(backup) } }
                    }
                }
            }
            return true
        }
        if let data = board.data(forType: .png) ?? board.data(forType: .tiff).flatMap({ NSBitmapImageRep(data: $0)?.representation(using: .png, properties: [:]) }), board.string(forType: .string).map(isLink) ?? true,
           let folder = try? Kept.folder() {
            let file = folder.appendingPathComponent("Image.png")
            guard (try? data.write(to: file)) != nil else { return false }
            model.send(Clip(files: [file]))
            return true
        }
        guard let clip = Clip(board) else { return false }
        model.send(clip)
        return true
    }
}
