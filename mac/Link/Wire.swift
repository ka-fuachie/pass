import Foundation

/// The messages both apps understand. docs/protocol.md says what each one means.
enum Wire {
    static let port: UInt16 = 47811
    static let version = 1
    static let maxBody = 1 << 20
    /// Longer text goes as a file, because the phone's clipboard cannot hold much more.
    static let maxText = 200_000
    static let chunk = 1 << 17

    static func message(_ type: Character, _ body: Data) -> Data {
        var message = Data(capacity: 5 + body.count)
        message.append(type.asciiValue!)
        withUnsafeBytes(of: UInt32(body.count).bigEndian) { message.append(contentsOf: $0) }
        message.append(body)
        return message
    }

    static func json(_ fields: [String: Any?]) -> Data {
        (try? JSONSerialization.data(withJSONObject: fields.compactMapValues { $0 })) ?? Data("{}".utf8)
    }
}

typealias Fields = [String: Any]

extension Dictionary where Key == String, Value == Any {
    func text(_ name: String) -> String? { self[name] as? String }
    func number(_ name: String) -> Int64? { (self[name] as? NSNumber)?.int64Value }
}
