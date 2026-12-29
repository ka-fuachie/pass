import SwiftUI

extension Color {
    static let accent = Color(red: 10 / 255, green: 132 / 255, blue: 1)
    static let dim = both(.white.withAlphaComponent(0.74), .black.withAlphaComponent(0.62))
    static let bad = both(NSColor(red: 1, green: 196 / 255, blue: 176 / 255, alpha: 1), NSColor(red: 168 / 255, green: 52 / 255, blue: 26 / 255, alpha: 1))
    /// Behind something that went wrong.
    static let badBack = both(NSColor(red: 1, green: 120 / 255, blue: 90 / 255, alpha: 0.2), NSColor(red: 214 / 255, green: 72 / 255, blue: 38 / 255, alpha: 0.13))
    /// On top of `primary`.
    static let paper = both(NSColor(red: 28 / 255, green: 32 / 255, blue: 42 / 255, alpha: 1), .white)
    /// Lets the glass through, a little brighter when it is dark and a little darker when it is light.
    static func fill(_ much: Double) -> Color { both(.white.withAlphaComponent(much), .black.withAlphaComponent(much * 0.55)) }

    static func both(_ dark: NSColor, _ light: NSColor) -> Color {
        Color(nsColor: NSColor(name: nil) { $0.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua ? dark : light })
    }

    init(_ hex: UInt32) { self.init(red: Double(hex >> 16 & 255) / 255, green: Double(hex >> 8 & 255) / 255, blue: Double(hex & 255) / 255) }
}

/// A round button with only a picture.
struct RoundButton: View {
    let symbol: String, name: String
    var side = 28.0, glyph = 13.0
    var back = Color.fill(0.14), ink = Color.primary
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol).font(.system(size: glyph, weight: .medium)).foregroundStyle(ink).frame(width: side, height: side).background(back, in: .circle).contentShape(.circle)
        }
        .buttonStyle(Pressed()).help(name).accessibilityLabel(name)
    }
}

struct Pressed: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { configuration.label.opacity(configuration.isPressed ? 0.6 : 1) }
}

/// The coloured square before a name, or the picture itself.
struct Tile: View {
    /// Up to the phone, or down from it.
    enum Way { case up, down }

    let kind: String, name: String
    var side = 38.0
    var picture: NSImage?
    var file: URL?
    /// A small arrow on the corner, while it moves.
    var way: Way?
    @State private var loaded: NSImage?

    var body: some View {
        let look = self.look
        ZStack {
            look.back
            if let shown = picture ?? loaded { Image(nsImage: shown).resizable().scaledToFill() }
            else { Image(systemName: look.symbol).font(.system(size: side * 0.42, weight: .regular)).foregroundStyle(look.ink) }
        }
        .frame(width: side, height: side).clipShape(.rect(cornerRadius: side * 0.24))
        // The arrow stands in a hole, because there is glass behind it and no colour to put around it.
        .overlay(alignment: .bottomTrailing) { if way != nil { Circle().frame(width: 21, height: 21).offset(x: 7, y: 6).blendMode(.destinationOut) } }
        .compositingGroup()
        .overlay(alignment: .bottomTrailing) {
            if let way { Image(systemName: way == .up ? "arrow.up" : "arrow.down").font(.system(size: 9, weight: .heavy)).foregroundStyle(.white).frame(width: 17, height: 17).background(Color.accent, in: .circle).offset(x: 5, y: 4) }
        }
        .accessibilityHidden(true)
        .task(id: file) {
            guard picture == nil, let file, file.isPicture else { return }
            loaded = await Task.detached { NSImage.small(file) }.value
        }
    }

    private var look: (back: Color, ink: Color, symbol: String) {
        let end = (name as NSString).pathExtension.lowercased()
        switch kind {
        // The only one that is nearly white, so it turns around when what is behind it is white too.
        case "text":
            let cream = NSColor(Color(0xF4F1E8)), ink = NSColor(Color(0x3A3A3A))
            return (Color.both(cream, ink), Color.both(ink, cream), "textformat")
        case "link": return (Color(0x2F7BD9), .white, "globe")
        case "folder": return (Color(0x3E7CB8), .white, "folder")
        case "image": return (Color(0x8E5560), .white, "photo")
        default: break
        }
        switch end {
        case "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "tiff": return (Color(0x8E5560), .white, "photo")
        case "mov", "mp4", "mkv", "webm", "avi", "m4v", "3gp": return (Color(0x4A4F63), .white, "film")
        case "zip", "gz", "tar", "rar", "7z", "apk", "dmg": return (Color(0x7A6A4F), .white, "doc.zipper")
        case "pdf": return (Color(0xD9483B), .white, "doc.text")
        default: return (Color(0x5A6072), .white, "doc")
        }
    }
}

struct Heading: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View { Text(text).font(.system(size: 12, weight: .semibold)).foregroundStyle(Color.dim).frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 18) }
}

/// Any phone, on the same 24 by 24 grid as in the design.
struct PhoneMark: View {
    let side: Double
    var line = 1.3

    var body: some View {
        let scale = side / 24
        Path { path in
            path.addRoundedRect(in: CGRect(x: 5 * scale, y: 2 * scale, width: 14 * scale, height: 20 * scale), cornerSize: CGSize(width: 2 * scale, height: 2 * scale))
            path.move(to: CGPoint(x: 12 * scale, y: 18 * scale))
            path.addLine(to: CGPoint(x: 12.01 * scale, y: 18 * scale))
        }
        .stroke(style: StrokeStyle(lineWidth: line * scale, lineCap: .round, lineJoin: .round)).frame(width: side, height: side).accessibilityHidden(true)
    }
}
