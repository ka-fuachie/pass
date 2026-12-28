// Does on a Mac what a person would. check/mac/Mac.kt runs it.
//   hands names             what can be pressed or read in Pass now
//   hands press "Settings"  presses what is called that, or starts with it
//   hands key               presses ⌥⌘S
//   hands click             clicks the icon in the menu bar
//   hands copy <file>...    copies files, as Finder does
//   hands copyimage <file>  copies a picture, as "Copy image" does
//   hands drag <what> <x> <y> <picture>
//                           drags a file, "image" (one that is only made when it is dropped, like in a browser), or a link from the
//                           middle of the screen into the popup, x and y points from its top left corner. Takes a picture before the drop
//   hands share <file or link>   picks Pass in the Share menu
import AppKit
import ApplicationServices
import UniformTypeIdentifiers

let arguments = CommandLine.arguments.dropFirst().map { $0 }
let id = "dev.fuachie.pass"

struct Found { let role: String, name: String, at: AXUIElement }
var found: [Found] = []
func read(_ at: AXUIElement, _ what: String) -> CFTypeRef? { var value: CFTypeRef?; return AXUIElementCopyAttributeValue(at, what as CFString, &value) == .success ? value : nil }
func look(_ at: AXUIElement, _ deep: Int = 0) {
    let role = read(at, "AXRole") as? String ?? ""
    let name = [read(at, "AXTitle"), read(at, "AXDescription"), read(at, "AXValue")].compactMap { $0 as? String }.first { !$0.isEmpty } ?? ""
    if !name.isEmpty { found.append(Found(role: role, name: name, at: at)) }
    if deep < 40 { (read(at, "AXChildren") as? [AXUIElement] ?? []).forEach { look($0, deep + 1) } }
}
func lookAtPass() {
    for app in NSRunningApplication.runningApplications(withBundleIdentifier: id) {
        let pass = AXUIElementCreateApplication(app.processIdentifier)
        AXUIElementSetMessagingTimeout(pass, 5)
        (read(pass, "AXWindows") as? [AXUIElement] ?? []).forEach { look($0) }
        if let bar = read(pass, "AXExtrasMenuBar") { look(bar as! AXUIElement) }
    }
}
func popup() -> CGRect? {
    let pids = Set(NSRunningApplication.runningApplications(withBundleIdentifier: id).map(\.processIdentifier))
    let all = CGWindowListCopyWindowInfo([.optionOnScreenOnly], kCGNullWindowID) as? [[String: Any]] ?? []
    return all.filter { pids.contains($0[kCGWindowOwnerPID as String] as? pid_t ?? 0) }.compactMap { CGRect(dictionaryRepresentation: $0[kCGWindowBounds as String] as! CFDictionary) }.first { $0.width == 320 }
}

switch arguments.first {
case "names":
    lookAtPass()
    print(found.map { "\($0.role)\t\($0.name.replacingOccurrences(of: "\n", with: " "))" }.joined(separator: "\n"))
case "press", "click":
    lookAtPass()
    let want = arguments.first == "click" ? "Pass, " : arguments[1]
    let could = found.filter { ["AXButton", "AXCheckBox", "AXSwitch", "AXMenuBarItem", "AXMenuItem"].contains($0.role) }
    guard let one = could.first(where: { $0.name == want }) ?? could.first(where: { $0.name.hasPrefix(want) }) else {
        print("nothing is called \(want), trusted: \(AXIsProcessTrusted()), there is: " + could.map(\.name).joined(separator: " | "))
        exit(1)
    }
    let done = AXUIElementPerformAction(one.at, "AXPress" as CFString)
    // It can work and still take too long to say so.
    exit(done == .success || done == .cannotComplete ? 0 : 1)
case "key":
    for down in [true, false] {
        let event = CGEvent(keyboardEventSource: nil, virtualKey: 1, keyDown: down)!
        event.flags = [.maskAlternate, .maskCommand]
        event.post(tap: .cghidEventTap)
        usleep(50_000)
    }
case "copy":
    NSPasteboard.general.clearContents()
    // With the name as text next to it, like Finder does.
    let items = arguments.dropFirst().map { path in
        let item = NSPasteboardItem(), url = URL(fileURLWithPath: path)
        item.setString(url.absoluteString, forType: .fileURL)
        item.setString(url.lastPathComponent, forType: .string)
        return item
    }
    NSPasteboard.general.writeObjects(items)
    print(NSPasteboard.general.types ?? [], (NSPasteboard.general.readObjects(forClasses: [NSURL.self], options: [.urlReadingFileURLsOnly: true]) as? [URL]) ?? [])
case "copyimage":
    NSPasteboard.general.clearContents()
    NSPasteboard.general.writeObjects([NSImage(contentsOfFile: arguments[1])!])
case "drag": drag()
case "share": share()
default: print("what?"); exit(2)
}

// MARK: Dragging

/// Something to drag, in the middle of the screen.
final class Handle: NSView, NSDraggingSource, NSFilePromiseProviderDelegate {
    var what = ""
    override func draw(_ dirtyRect: NSRect) { NSColor.systemOrange.setFill(); bounds.fill() }
    override func mouseDown(with event: NSEvent) {}
    override func mouseDragged(with event: NSEvent) {
        let writer: NSPasteboardWriting = what == "image" ? NSFilePromiseProvider(fileType: UTType.png.identifier, delegate: self)
            : what.hasPrefix("http") ? URL(string: what)! as NSURL : URL(fileURLWithPath: what) as NSURL
        let item = NSDraggingItem(pasteboardWriter: writer)
        item.setDraggingFrame(bounds, contents: NSImage(systemSymbolName: "doc.fill", accessibilityDescription: nil))
        beginDraggingSession(with: [item], event: event, source: self)
    }
    func draggingSession(_ session: NSDraggingSession, sourceOperationMaskFor context: NSDraggingContext) -> NSDragOperation { .copy }
    func draggingSession(_ session: NSDraggingSession, endedAt at: NSPoint, operation: NSDragOperation) { print(operation == .copy ? "dropped" : "not taken") }
    func filePromiseProvider(_ provider: NSFilePromiseProvider, fileNameForType type: String) -> String { "from the web.png" }
    func filePromiseProvider(_ provider: NSFilePromiseProvider, writePromiseTo url: URL, completionHandler done: @escaping (Error?) -> Void) {
        do { try Data(contentsOf: URL(fileURLWithPath: "check/phone/picture.png")).write(to: url); done(nil) } catch { done(error) }
    }
}

func drag() {
    let app = NSApplication.shared
    app.setActivationPolicy(.regular)
    let screen = NSScreen.screens[0].frame
    let window = NSWindow(contentRect: NSRect(x: screen.midX - 30, y: screen.midY - 130, width: 60, height: 60), styleMask: .borderless, backing: .buffered, defer: false)
    let handle = Handle(frame: NSRect(x: 0, y: 0, width: 60, height: 60))
    handle.what = arguments[1]
    window.contentView = handle
    window.level = .floating
    window.makeKeyAndOrderFront(nil)
    app.activate(ignoringOtherApps: true)
    let x = Double(arguments[2])!, y = Double(arguments[3])!, picture = arguments[4]
    Thread.detachNewThread {
        sleep(1)
        var at = CGPoint(x: screen.midX, y: screen.midY + 100)
        func mouse(_ kind: CGEventType) { CGEvent(mouseEventSource: nil, mouseType: kind, mouseCursorPosition: at, mouseButton: .left)?.post(tap: .cghidEventTap); usleep(16_000) }
        func move(_ to: CGPoint, _ steps: Int = 40) { let from = at; for i in 1...steps { at = CGPoint(x: from.x + (to.x - from.x) * Double(i) / Double(steps), y: from.y + (to.y - from.y) * Double(i) / Double(steps)); mouse(.leftMouseDragged) } }
        mouse(.mouseMoved); mouse(.leftMouseDown); usleep(200_000)
        move(CGPoint(x: at.x, y: at.y - 40), 10)
        // A link has to come closer than a file.
        move(CGPoint(x: at.x + 60, y: arguments[1].hasPrefix("http") ? 25 : 150))
        usleep(900_000)
        guard let frame = popup() else { print("the popup did not open"); mouse(.leftMouseUp); usleep(500_000); exit(1) }
        move(CGPoint(x: frame.minX + x, y: frame.minY + y))
        usleep(600_000)
        let shot = Process(); shot.executableURL = URL(fileURLWithPath: "/usr/sbin/screencapture"); shot.arguments = ["-x", picture]; try? shot.run(); shot.waitUntilExit()
        mouse(.leftMouseUp)
        sleep(4)
        exit(0)
    }
    app.run()
}

// MARK: Sharing

func share() {
    let app = NSApplication.shared
    app.setActivationPolicy(.regular)
    let window = NSWindow(contentRect: NSRect(x: 200, y: 300, width: 200, height: 100), styleMask: .titled, backing: .buffered, defer: false)
    window.makeKeyAndOrderFront(nil)
    app.activate(ignoringOtherApps: true)
    let item: Any = arguments[1].hasPrefix("http") ? URL(string: arguments[1])! : URL(fileURLWithPath: arguments[1])
    DispatchQueue.main.asyncAfter(deadline: .now() + 1) {
        guard let service = NSSharingService(named: NSSharingService.Name(id + ".share")) else { print("Pass is not in the Share menu"); exit(1) }
        print("can send it: \(service.canPerform(withItems: [item]))")
        service.perform(withItems: [item])
        DispatchQueue.main.asyncAfter(deadline: .now() + 6) { exit(0) }
    }
    app.run()
}
