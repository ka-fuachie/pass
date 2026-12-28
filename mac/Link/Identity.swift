import CryptoKit
import Foundation
import Security

struct Trouble: LocalizedError {
    let errorDescription: String?
    init(_ text: String) { errorDescription = text }
}

/// This Mac's own key and certificate. Made once, and the key never leaves the Mac.
struct Identity {
    let identity: SecIdentity
    let fingerprint: String

    /// macOS has no public way to make a certificate, so the openssl that comes with it does.
    static func loadOrCreate(in folder: URL) throws -> Identity {
        let file = folder.appendingPathComponent("identity.p12")
        if FileManager.default.fileExists(atPath: file.path) { return try patiently(file) }
        // About one new file in thirty comes back from macOS without its key, and says that all went well. So a new one only
        // counts when it can be read. An old one is never replaced, because the phone knows it.
        for _ in 1...10 {
            try create(file)
            if let good = try? patiently(file) { return good }
            unreadable += 1
            try FileManager.default.removeItem(at: file)
        }
        throw Trouble("macOS could not read any of the keys it made")
    }

    /// For the checks: how many files had to be read again, and how many had to be made again.
    private(set) static var again = 0, unreadable = 0

    private static func patiently(_ file: URL) throws -> Identity {
        for _ in 1...4 {
            if let good = try? read(file) { return good }
            again += 1
            usleep(150_000)
        }
        return try read(file)
    }

    private static func read(_ file: URL) throws -> Identity {
        // Only in memory. In the keychain, macOS would ask for a password after every update.
        let options: [CFString: Any] = [kSecImportExportPassphrase: word, kSecImportToMemoryOnly: true]
        var found: CFArray?
        let status = SecPKCS12Import(try Data(contentsOf: file) as CFData, options as CFDictionary, &found)
        guard status == errSecSuccess, let first = (found as? [[String: Any]])?.first,
              let any = first[kSecImportItemIdentity as String] else {
            throw Trouble("Could not read the key: \(status)")
        }
        let identity = any as! SecIdentity
        var certificate: SecCertificate?
        SecIdentityCopyCertificate(identity, &certificate)
        guard let certificate else { throw Trouble("The key has no certificate") }
        return Identity(identity: identity, fingerprint: fingerprint(certificate))
    }

    static func fingerprint(_ certificate: SecCertificate) -> String {
        hex(SHA256.hash(data: SecCertificateCopyData(certificate) as Data))
    }

    /// The file format wants one. What protects the file is that only this user can read it.
    private static let word = "pass"

    private static func create(_ file: URL) throws {
        let work = file.deletingLastPathComponent().appendingPathComponent("new-" + UUID().uuidString)
        try FileManager.default.createDirectory(at: work, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
        defer { try? FileManager.default.removeItem(at: work) }
        let key = work.appendingPathComponent("key").path, certificate = work.appendingPathComponent("certificate").path
        let bundle = work.appendingPathComponent("bundle")
        try openssl("ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", key)
        try openssl("req", "-x509", "-new", "-sha256", "-key", key, "-days", "20000", "-subj", "/CN=Pass", "-out", certificate)
        try openssl("pkcs12", "-export", "-name", "pass", "-inkey", key, "-in", certificate, "-out", bundle.path, "-passout", "pass:" + word)
        try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: bundle.path)
        try FileManager.default.moveItem(at: bundle, to: file)
    }

    private static func openssl(_ arguments: String...) throws {
        let process = Process(), errors = Pipe()
        process.executableURL = URL(fileURLWithPath: "/usr/bin/openssl")
        process.arguments = arguments
        process.standardOutput = FileHandle.nullDevice
        process.standardError = errors
        try process.run()
        let said = errors.fileHandleForReading.readDataToEndOfFile()
        process.waitUntilExit()
        guard process.terminationStatus == 0 else {
            throw Trouble("openssl \(arguments[0]) failed: " + String(decoding: said, as: UTF8.self))
        }
    }
}

func hex(_ bytes: some Sequence<UInt8>) -> String { bytes.map { String(format: "%02x", $0) }.joined() }

func unhex(_ text: String) -> Data? {
    let digits = Array(text)
    guard digits.count % 2 == 0 else { return nil }
    var data = Data()
    for i in stride(from: 0, to: digits.count, by: 2) {
        guard let byte = UInt8(String(digits[i...i + 1]), radix: 16) else { return nil }
        data.append(byte)
    }
    return data
}
