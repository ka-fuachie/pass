import Foundation

/// One row of the received list.
struct Entry: Codable, Identifiable, Equatable {
    let id: String
    /// text, link, files, folder or image
    let kind: String
    let label: String
    let text: String?
    let files: [URL]
    let count: Int
    let size: Int64
    let time: Date

    /// "3.2 MB, 17:12"
    func about(_ now: Date) -> String {
        let what = switch kind {
        case "text": "Text"
        case "link": "Link"
        case "folder": (count == 1 ? "1 file" : "\(count) files") + ", " + bytes(size)
        default: bytes(size)
        }
        return what + ", " + moment(now)
    }

    private func moment(_ now: Date) -> String {
        if now.timeIntervalSince(time) < 60 { return "just now" }
        if Calendar.current.isDate(time, inSameDayAs: now) { return time.formatted(date: .omitted, time: .shortened) }
        if let before = Calendar.current.date(byAdding: .day, value: -1, to: now), Calendar.current.isDate(time, inSameDayAs: before) { return "yesterday" }
        return time.formatted(.dateTime.day().month(.abbreviated))
    }
}

/// "3.2 MB"
func bytes(_ count: Int64) -> String {
    switch count {
    case ..<1000: "\(count) bytes"
    case ..<1_000_000: "\(count / 1000) KB"
    case ..<10_000_000: String(format: "%.1f MB", Double(count) / 1e6)
    case ..<1_000_000_000: "\(count / 1_000_000) MB"
    default: String(format: "%.1f GB", Double(count) / 1e9)
    }
}

func brief(_ text: String) -> String {
    String(text.prefix(300)).split(whereSeparator: \.isWhitespace).joined(separator: " ")
}

/// "https://www.example.com/" as "example.com"
func short(_ url: String) -> String {
    let bare = brief(url).replacingOccurrences(of: "^https?://(www\\.)?", with: "", options: [.regularExpression, .caseInsensitive])
    return bare.hasSuffix("/") ? String(bare.dropLast()) : bare
}

func isLink(_ text: String) -> Bool {
    let text = text.trimmingCharacters(in: .whitespacesAndNewlines)
    return text.range(of: "^https?://\\S+$", options: [.regularExpression, .caseInsensitive]) != nil && URL(string: text) != nil
}

/// The last 100 things that arrived. Used from one queue.
final class History {
    private(set) var entries: [Entry]
    private let file: URL

    init(file: URL) {
        self.file = file
        entries = (try? JSONDecoder().decode([Entry].self, from: Data(contentsOf: file))) ?? []
    }

    func add(_ item: Received) -> Entry {
        let label = item.kind == "link" ? short(item.label) : brief(item.label)
        let entry = Entry(id: item.id, kind: item.kind, label: label, text: item.text, files: item.files, count: item.count, size: item.size, time: Date())
        keep([entry] + entries)
        return entry
    }

    func clear() { keep([]) }

    private func keep(_ all: [Entry]) {
        let next = Array(all.prefix(100)), ids = Set(next.map(\.id))
        // A copied image has no other home than this list. Files in Downloads stay.
        for old in entries where old.kind == "image" && !ids.contains(old.id) { old.files.forEach { try? FileManager.default.removeItem(at: $0) } }
        entries = next
        try? JSONEncoder().encode(next).write(to: file, options: .atomic)
    }
}
