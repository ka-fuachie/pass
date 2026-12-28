import AppKit
import ImageIO
import UniformTypeIdentifiers

/// Something on this Mac that can be sent.
struct Clip {
    enum Content { case text(String), files([URL]), image(Data) }

    let content: Content
    let label: String
    /// Folders are looked through later, so theirs is not known at first.
    var size: Int64?
    var picture: NSImage?

    var kind: String {
        switch content {
        case .text(let text): isLink(text) ? "link" : "text"
        case .image: "image"
        case .files(let urls): urls.count == 1 && urls[0].isFolder ? "folder" : "files"
        }
    }

    /// Reads what was copied, or what is being dragged.
    init?(_ board: NSPasteboard) {
        let types = board.types ?? []
        if let urls = board.readObjects(forClasses: [NSURL.self], options: [.urlReadingFileURLsOnly: true]) as? [URL], !urls.isEmpty {
            content = .files(urls)
            label = urls.count == 1 ? urls[0].lastPathComponent : "\(urls.count) files"
            if !urls.contains(where: \.isFolder) { size = urls.reduce(0) { $0 + $1.length } }
            if urls.count == 1 { picture = NSImage.small(urls[0]) }
            return
        }
        // Text first: a spreadsheet or a web page also offers a picture of what was copied.
        if let text = board.string(forType: .string), !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            // Password managers mark what nobody should see.
            let secret = types.contains(NSPasteboard.PasteboardType("org.nspasteboard.ConcealedType"))
            content = .text(text)
            label = secret ? "••••••••" : isLink(text) ? short(text) : brief(text)
            return
        }
        if let data = board.data(forType: .png) ?? board.data(forType: .tiff).flatMap({ NSBitmapImageRep(data: $0)?.representation(using: .png, properties: [:]) }) {
            content = .image(data)
            label = "Image"
            size = Int64(data.count)
            picture = NSImage(data: data)?.scaled(76)
            return
        }
        if let url = (board.readObjects(forClasses: [NSURL.self]) as? [URL])?.first(where: { !$0.isFileURL }) {
            content = .text(url.absoluteString)
            label = short(url.absoluteString)
            return
        }
        return nil
    }

    init?(text: String) {
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        content = .text(text)
        label = isLink(text) ? short(text) : brief(text)
    }

    init(files: [URL]) {
        content = .files(files)
        label = files.count == 1 ? files[0].lastPathComponent : "\(files.count) files"
    }
}

/// Files Pass made itself, to send them. They go when they have arrived.
enum Kept {
    static func folder() throws -> URL {
        let folder = Place.home.appendingPathComponent("outbox/" + UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }

    static func forget(_ item: Outgoing) {
        let root = Place.home.appendingPathComponent("outbox").standardizedFileURL.path
        for source in item.sources {
            let inside = source.file.standardizedFileURL.path
            guard inside.hasPrefix(root + "/"), let folder = inside.dropFirst(root.count + 1).split(separator: "/").first else { continue }
            try? FileManager.default.removeItem(atPath: root + "/" + folder)
        }
    }
}

extension Outgoing {
    /// Looks through folders, so not on the main queue.
    static func of(_ clip: Clip) throws -> Outgoing? {
        switch clip.content {
        case .files(let urls): return Outgoing(files: urls)
        case .image(let data):
            let file = try Kept.folder().appendingPathComponent("Image.png")
            try data.write(to: file)
            return Outgoing(image: file, label: "Image")
        case .text(let text) where text.utf8.count > Wire.maxText:
            let file = try Kept.folder().appendingPathComponent("Text.txt")
            try Data(text.utf8).write(to: file)
            return Outgoing(files: [file])
        case .text(let text):
            let link = isLink(text)
            return Outgoing(kind: link ? "link" : "text", label: clip.label, text: link ? text.trimmingCharacters(in: .whitespacesAndNewlines) : text)
        }
    }
}

extension URL {
    var isFolder: Bool { (try? resourceValues(forKeys: [.isDirectoryKey]))?.isDirectory == true }
    var length: Int64 { Int64((try? resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? 0) }
    var isPicture: Bool { UTType(filenameExtension: pathExtension)?.conforms(to: .image) == true }
}

extension NSImage {
    /// A small version of a picture file, without reading the big one into memory.
    static func small(_ url: URL) -> NSImage? {
        guard url.isPicture, let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: 160, kCGImageSourceCreateThumbnailWithTransform: true] as [CFString: Any] as CFDictionary)
        else { return nil }
        return NSImage(cgImage: image, size: .zero)
    }

    func scaled(_ side: CGFloat) -> NSImage {
        let scale = max(side / max(size.width, 1), side / max(size.height, 1))
        let next = NSSize(width: size.width * scale, height: size.height * scale)
        return NSImage(size: next, flipped: false) { self.draw(in: $0); return true }
    }
}
