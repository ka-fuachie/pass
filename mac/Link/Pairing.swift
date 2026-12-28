import CryptoKit
import Foundation

/// The device this one is paired with.
struct Paired: Codable, Equatable {
    var fingerprint: String
    var name: String
}

/// What the pairing screen shows. The phone has to prove that somebody saw it.
struct Invitation: Equatable {
    let secret: Data
    /// Empty after three wrong tries, because more of them could guess it. The QR code stays good.
    let code: String
    let until: Date

    static let life = 120.0

    init(withCode: Bool) {
        secret = Self.nonce()
        code = withCode ? String(format: "%04d", Int.random(in: 0..<10_000)) : ""
        until = Date().addingTimeInterval(Self.life)
    }

    var qr: String {
        "pass:1:" + secret.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }

    static func nonce() -> Data { SymmetricKey(size: .bits128).withUnsafeBytes { Data($0) } }
}

/// The Mac's side of one try. docs/protocol.md explains why it works like this.
struct PairingTry {
    enum Step { case say(Fields), wrong, done, ignore }

    let invitation: Invitation
    let mac: String, phone: String
    /// Somebody has seen a part of the code, so it cannot be used again.
    private(set) var touchedCode = false
    private var place = 0
    private var nonce = Data()
    private var theirs: String?
    private var proven = false

    init(_ invitation: Invitation, mac: String, phone: String) {
        self.invitation = invitation
        self.mac = mac
        self.phone = phone
    }

    mutating func answer(_ message: Fields) -> Step {
        if message["no"] != nil { return .wrong }
        if message["saved"] != nil { return proven ? .done : .wrong }
        if proven { return .wrong }
        if let proof = message.text("qr") {
            guard same(proof, sign(invitation.secret, "pass-qr|phone|\(mac)|\(phone)")) else { return .wrong }
            proven = true
            return .say(["qr": sign(invitation.secret, "pass-qr|mac|\(mac)|\(phone)")])
        }
        let digits = Array(invitation.code)
        guard digits.count == 4, message.number("place") == Int64(place) else { return .wrong }
        touchedCode = true
        if let commit = message.text("commit") {
            guard theirs == nil else { return .wrong } // It may only commit once for each digit.
            theirs = commit
            nonce = Invitation.nonce()
            return .say(["place": place, "commit": commitment(nonce, "mac", digits[place])])
        }
        guard let shown = message.text("nonce").flatMap(unhex), shown.count == 16, let commit = theirs,
              same(commit, commitment(shown, "phone", digits[place])) else { return .wrong }
        theirs = nil
        let mine = nonce, at = place
        place += 1
        proven = place == digits.count
        return .say(["place": at, "nonce": hex(mine)])
    }

    private func commitment(_ nonce: Data, _ role: String, _ digit: Character) -> String {
        sign(nonce, "pass-code|\(role)|\(place)|\(digit)|\(mac)|\(phone)")
    }

    private func sign(_ key: Data, _ text: String) -> String {
        hex(HMAC<SHA256>.authenticationCode(for: Data(text.utf8), using: SymmetricKey(data: key)))
    }

    /// Takes as long for a near miss as for a far one.
    private func same(_ a: String, _ b: String) -> Bool {
        let a = Array(a.utf8), b = Array(b.utf8)
        return a.count == b.count && zip(a, b).reduce(0) { $0 | ($1.0 ^ $1.1) } == 0
    }
}
