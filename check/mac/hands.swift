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
//   hands dock <name> <x> <y> <picture>
//                           drags the file with that name out of the Downloads stack in the Dock, and says what another app could see of it
//   hands nothing           drags across the empty desktop up to the top, and says whether the popup opened
//   hands look dark|light   changes the look of macOS
//   hands wallpaper         something with colours behind the glass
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
case "dock": dock()
case "wallpaper": wallpaper()
case "nothing": nothing()
case "look":
    // What the switch in the settings does. There is no public way.
    typealias Switch = @convention(c) (Bool) -> Void
    let sky = dlopen("/System/Library/PrivateFrameworks/SkyLight.framework/SkyLight", RTLD_NOW)
    guard let set = dlsym(sky, "SLSSetAppearanceThemeLegacy") else { print("macOS has no switch for it"); exit(1) }
    unsafeBitCast(set, to: Switch.self)(arguments[1] == "dark")
    usleep(500_000)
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

/// The mouse, for a drag that begins where it is told to.
var at = CGPoint.zero
func mouse(_ kind: CGEventType) { CGEvent(mouseEventSource: nil, mouseType: kind, mouseCursorPosition: at, mouseButton: .left)?.post(tap: .cghidEventTap); usleep(16_000) }
func move(_ to: CGPoint, _ steps: Int = 40) { let from = at; for i in 1...steps { at = CGPoint(x: from.x + (to.x - from.x) * Double(i) / Double(steps), y: from.y + (to.y - from.y) * Double(i) / Double(steps)); mouse(.leftMouseDragged) } }

/// Up towards the menu bar, into the popup that should be open by then, and lets go.
func carry(near: Double, x: Double, y: Double, picture: String, half: String? = nil) {
    mouse(.mouseMoved); mouse(.leftMouseDown); usleep(200_000)
    move(CGPoint(x: at.x, y: at.y - 40), 10)
    if let half { usleep(300_000); let shot = Process(); shot.executableURL = URL(fileURLWithPath: "/usr/sbin/screencapture"); shot.arguments = ["-x", half]; try? shot.run(); shot.waitUntilExit() }
    move(CGPoint(x: at.x + (half == nil ? 60 : -60), y: near))
    usleep(900_000)
    guard let frame = popup() else { print("the popup did not open"); mouse(.leftMouseUp); usleep(500_000); exit(1) }
    move(CGPoint(x: frame.minX + x, y: frame.minY + y))
    usleep(600_000)
    let shot = Process(); shot.executableURL = URL(fileURLWithPath: "/usr/sbin/screencapture"); shot.arguments = ["-x", picture]; try? shot.run(); shot.waitUntilExit()
    mouse(.leftMouseUp)
}

/// A selection, or a window that is moved, looks the same to the mouse.
func nothing() {
    at = CGPoint(x: NSScreen.screens[0].frame.midX, y: NSScreen.screens[0].frame.midY + 100)
    mouse(.mouseMoved); mouse(.leftMouseDown); usleep(200_000)
    move(CGPoint(x: at.x + 60, y: 60)); usleep(900_000)
    let opened = popup() != nil
    mouse(.leftMouseUp)
    print(opened ? "opened" : "stayed closed")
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
        // A slow Mac takes a while to show it, and then the desktop would be dragged.
        sleep(3)
        at = CGPoint(x: screen.midX, y: screen.midY + 100)
        // A link has to come closer than a file.
        carry(near: arguments[1].hasPrefix("http") ? 25 : 150, x: x, y: y, picture: picture)
        sleep(4)
        exit(0)
    }
    app.run()
}

func frame(_ of: AXUIElement) -> CGRect? {
    guard let place = read(of, "AXPosition"), let size = read(of, "AXSize") else { return nil }
    var rect = CGRect.zero
    AXValueGetValue(place as! AXValue, .cgPoint, &rect.origin); AXValueGetValue(size as! AXValue, .cgSize, &rect.size)
    return rect
}

func dock() {
    guard let running = NSRunningApplication.runningApplications(withBundleIdentifier: "com.apple.dock").first else { print("no Dock"); exit(1) }
    let bar = AXUIElementCreateApplication(running.processIdentifier)
    func see() { found = []; look(bar) }
    see()
    guard let stack = found.first(where: { $0.name == "Downloads" }) else { print("the Dock has: " + found.map(\.name).joined(separator: " | ")); exit(1) }
    AXUIElementPerformAction(stack.at, "AXPress" as CFString)
    sleep(2)
    see()
    let name = arguments[1]
    guard let file = found.first(where: { $0.name.contains(name) }), let there = frame(file.at) else { print("the stack has: " + found.map { "\($0.role) \($0.name)" }.joined(separator: " | ")); exit(1) }
    print("\(file.role) \(file.name) at \(there)")

    // What an app that only watches can see of it.
    let app = NSApplication.shared
    app.setActivationPolicy(.accessory)
    let board = NSPasteboard(name: .drag), start = Date()
    var count = board.changeCount, heard: [String: Int] = [:]
    func time() -> String { String(format: "%.2f s", Date().timeIntervalSince(start)) }
    let watch = NSEvent.addGlobalMonitorForEvents(matching: [.leftMouseDown, .leftMouseDragged, .leftMouseUp]) { event in
        let name = event.type == .leftMouseDown ? "down" : event.type == .leftMouseUp ? "up" : "dragged"
        if heard[name] == nil { print("\(time()): first heard \(name)") }
        heard[name, default: 0] += 1
    }
    let poll = Timer(timeInterval: 0.02, repeats: true) { _ in
        guard board.changeCount != count else { return }
        count = board.changeCount
        print("\(time()): the drag pasteboard changed, pressed: \(NSEvent.pressedMouseButtons), types: \((board.types ?? []).map(\.rawValue).joined(separator: ", "))")
    }
    RunLoop.main.add(poll, forMode: .common)
    Thread.detachNewThread {
        usleep(300_000)
        at = CGPoint(x: there.midX, y: there.midY)
        carry(near: 150, x: Double(arguments[2])!, y: Double(arguments[3])!, picture: arguments[4], half: arguments[4].replacingOccurrences(of: ".png", with: "-half.png"))
        sleep(3)
        DispatchQueue.main.async { print("heard: \(heard), watching: \(watch != nil)"); exit(0) }
    }
    app.run()
}

/// Hills, so that there is something to see through the glass.
func wallpaper() {
    let size = NSScreen.screens[0].frame.size
    let image = NSImage(size: size, flipped: false) { frame in
        NSGradient(colors: [NSColor(red: 0.96, green: 0.62, blue: 0.40, alpha: 1), NSColor(red: 0.52, green: 0.45, blue: 0.72, alpha: 1), NSColor(red: 0.16, green: 0.33, blue: 0.62, alpha: 1)])!.draw(in: frame, angle: 90)
        for (i, color) in [NSColor(red: 0.99, green: 0.85, blue: 0.55, alpha: 1), NSColor(red: 0.86, green: 0.35, blue: 0.42, alpha: 1), NSColor(red: 0.20, green: 0.60, blue: 0.58, alpha: 1)].enumerated() {
            color.setFill(); NSBezierPath(ovalIn: NSRect(x: frame.width * (0.42 + 0.17 * Double(i)), y: frame.height * (0.72 - 0.16 * Double(i)), width: 170, height: 170)).fill()
        }
        return true
    }
    let file = FileManager.default.temporaryDirectory.appendingPathComponent("pass-wallpaper-\(UUID().uuidString).png")
    guard let data = image.tiffRepresentation.flatMap({ NSBitmapImageRep(data: $0) })?.representation(using: .png, properties: [:]), (try? data.write(to: file)) != nil else { exit(1) }
    for screen in NSScreen.screens { try? NSWorkspace.shared.setDesktopImageURL(file, for: screen) }
    usleep(800_000)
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
