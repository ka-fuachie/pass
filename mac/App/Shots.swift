import AppKit

/// `--shots <folder>` takes a picture of every state of the popup, with made up things in it. For the checks.
enum Shots {
    private(set) static var taking = false

    static func take(_ model: Model, _ panel: PopupPanel, to folder: URL) {
        taking = true
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let phone = Paired(fingerprint: "", name: "Note 20"), now = Date()
        func entry(_ kind: String, _ label: String, _ size: Int64 = 0, ago: Double, count: Int = 1, file: URL? = nil) -> Entry {
            Entry(id: label, kind: kind, label: label, text: kind == "text" || kind == "link" ? label : nil, files: file.map { [$0] } ?? [], count: count, size: size, time: now.addingTimeInterval(-ago))
        }
        let picture = URL(fileURLWithPath: "check/phone/picture.png")
        let list = [entry("files", "IMG_2041.jpg", 3_200_000, ago: 300, file: picture), entry("link", "gitmoji.dev", ago: 1500), entry("text", "Flat 4, second gate after the pharmacy", ago: 9000), entry("files", "offer-letter.pdf", 184_000, ago: 90_000)]
        let text = Clip(text: "npm create vite@latest")
        func going(_ kind: String, _ label: String, _ state: Outgoing.State, _ why: String = "", _ done: Int64 = 0, _ total: Int64 = 0) -> Link.Going { Link.Going(id: label, kind: kind, label: label, state: state, why: why, done: done, total: total, file: nil) }
        var movie = Clip(files: [URL(fileURLWithPath: "/x/Screen Recording 2026-12-28 at 14.05.22.mov")]); movie.size = 48_000_000
        var image = Clip(files: [picture]); image.size = 1_200_000; image.picture = NSImage(contentsOf: picture)
        let long = (1...14).map { entry("text", "Line \($0)", ago: Double($0) * 4000) }

        var states: [(String, () -> Void)] = [
            ("list", { model.pretend(Link.Now(connected: true, paired: phone), connected: true, received: list, clip: text) }),
            ("clip-file", { model.pretend(Link.Now(connected: true, paired: phone), connected: true, received: list, clip: movie) }),
            ("clip-image", { model.pretend(Link.Now(connected: true, paired: phone), connected: true, received: list, clip: image) }),
            ("clip-none", { model.pretend(Link.Now(connected: true, paired: phone), connected: true, received: list, clip: nil) }),
            ("fresh", { model.pretend(Link.Now(connected: true, paired: phone), connected: true, received: list, clip: text, fresh: list[0].id) }),
            ("sending", { model.pretend(Link.Now(connected: true, paired: phone, outgoing: [going("files", "demo.mov", .sending, "", 53, 100)]), connected: true, received: list, clip: movie) }),
            ("receiving", { model.pretend(Link.Now(connected: true, paired: phone, incoming: Progress(id: "x", kind: "files", label: "IMG_2050.jpg", done: 71, total: 100)), connected: true, received: list, clip: text) }),
            ("both", { model.pretend(Link.Now(connected: true, paired: phone, incoming: Progress(id: "x", kind: "files", label: "IMG_2050.jpg", done: 62, total: 100), outgoing: [going("files", "demo.mov", .sending, "", 53, 100)]), connected: true, received: list, clip: text) }),
            ("waiting", { model.pretend(Link.Now(paired: phone, outgoing: [going("text", "git rebase -i HEAD~3", .waiting)]), connected: false, received: list, clip: text) }),
            ("failed", { model.pretend(Link.Now(connected: true, paired: phone, outgoing: [going("files", "demo.mov", .failed, "space", 0, 100)]), connected: true, received: list, clip: text) }),
            ("empty", { model.pretend(Link.Now(connected: true, paired: phone), connected: true, received: [], clip: text) }),
            ("long", { model.pretend(Link.Now(connected: true, paired: phone), connected: true, received: long, clip: text) }),
            ("blocked", { model.pretend(Link.Now(paired: phone, blocked: true), connected: false, received: list, clip: nil) }),
            ("drop", { model.pretend(Link.Now(connected: true, paired: phone), connected: true, received: list, clip: text); model.drag = .near }),
            ("drop-over", { model.drag = .over("demo.mov") }),
            ("settings", { model.drag = .none; model.showsSettings = true }),
            ("pair", { model.showsSettings = false; model.pretend(Link.Now(invitation: Invitation(withCode: true)), connected: false, received: [], clip: nil) }),
            ("pair-wrong", { model.pretend(Link.Now(invitation: Invitation(withCode: true), failedTries: 1), connected: false, received: [], clip: nil) }),
            ("pair-closed", { model.pretend(Link.Now(invitation: Invitation(withCode: false), failedTries: 3), connected: false, received: [], clip: nil) }),
        ]
        // Some of them once more, for a Mac in the other mode.
        let named = Dictionary(uniqueKeysWithValues: states)
        states.append(("light-list", { NSApp.appearance = NSAppearance(named: .aqua); named["list"]!() }))
        for one in ["both", "failed", "empty", "settings", "pair-wrong", "drop", "drop-over"] {
            states.append(("light-" + one, { model.drag = .none; model.showsSettings = false; if one == "settings" { named["list"]!() }; if one == "drop-over" { named["drop"]!() }; named[one]!() }))
        }
        NSApp.appearance = NSAppearance(named: .darkAqua)
        guard let area = NSScreen.main?.visibleFrame else { return NSApp.terminate(nil) }
        // With its shadow, and with something behind it for the glass to show.
        let behind = NSWindow(contentRect: area, styleMask: .borderless, backing: .buffered, defer: false)
        behind.contentView = NSImageView(image: NSImage(size: area.size, flipped: false) { frame in
            NSColor.white.setFill(); frame.fill()
            NSGradient(colors: [.systemBlue, .systemPink])?.draw(in: NSRect(x: frame.midX, y: 0, width: frame.width * 0.25, height: frame.height), angle: 90)
            for line in 0..<40 { ("What is behind the popup " + String(line)).draw(at: NSPoint(x: frame.midX + 6, y: Double(line) * 24), withAttributes: [.font: NSFont.systemFont(ofSize: 17), .foregroundColor: NSColor.black]) }
            return true
        })
        states.append(("around-light", { behind.orderFrontRegardless(); panel.orderFrontRegardless(); model.drag = .none; model.showsSettings = false; named["both"]!() }))
        states.append(("around-dark", { NSApp.appearance = NSAppearance(named: .darkAqua) }))
        states.append(("around-dark-bare", { panel.hasShadow = false }))
        panel.anchor = NSPoint(x: area.maxX - 240, y: area.maxY - 6)
        panel.makeKeyAndOrderFront(nil)
        var number = 0
        func next() {
            guard !states.isEmpty else { return icons(folder) }
            let (name, set) = states.removeFirst()
            number += 1
            set()
            let file = folder.appendingPathComponent(String(format: "%02d-%@.png", number, name))
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.9) {
                let shot = Process()
                shot.executableURL = URL(fileURLWithPath: "/usr/sbin/screencapture")
                let around = panel.frame.insetBy(dx: -40, dy: -40), top = NSScreen.screens[0].frame.maxY
                shot.arguments = name.hasPrefix("around") ? ["-x", "-R\(Int(around.minX)),\(Int(top - around.maxY)),\(Int(around.width)),\(Int(around.height))", file.path] : ["-x", "-o", "-l\(panel.windowNumber)", file.path]
                shot.terminationHandler = { _ in DispatchQueue.main.async(execute: next) }
                try? shot.run()
            }
        }
        next()
    }

    /// The states of the menu bar icon, large, next to each other.
    private static func icons(_ folder: URL) {
        let all: [MenuIcon.Middle] = [.arrow(0, 1), .none, .arrow(-3, 1), .arrow(3, 1), .arrow(-2, -1), .tick]
        let image = NSImage(size: NSSize(width: 60 * all.count, height: 60), flipped: false) { frame in
            NSColor.white.setFill(); frame.fill()
            for (i, one) in all.enumerated() { MenuIcon.image(one, side: 36).draw(in: NSRect(x: 60 * i + 12, y: 12, width: 36, height: 36)) }
            return true
        }
        if let data = image.tiffRepresentation, let png = NSBitmapImageRep(data: data)?.representation(using: .png, properties: [:]) { try? png.write(to: folder.appendingPathComponent("90-icons.png")) }
        NSApp.terminate(nil)
    }
}
