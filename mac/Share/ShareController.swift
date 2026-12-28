import AppKit
import UniformTypeIdentifiers

/// "Pass" in the Share menu. It has no screen of its own. macOS keeps it in a sandbox, so it only tells the app what to send.
@objc(ShareController) final class ShareController: NSViewController {
    override func loadView() { view = NSView(frame: NSRect(x: 0, y: 0, width: 1, height: 1)) }

    override func viewDidLoad() {
        super.viewDidLoad()
        Task { @MainActor in
            await send()
            extensionContext?.completeRequest(returningItems: nil)
        }
    }

    private func send() async {
        let providers = (extensionContext?.inputItems as? [NSExtensionItem] ?? []).flatMap { $0.attachments ?? [] }
        var files: [String] = [], links: [String] = [], texts: [String] = []
        for provider in providers {
            var url = await load(provider, .fileURL)
            if url == nil { url = await load(provider, .url) }
            if let url { if let file = path(url) { files.append(file) } else { links.append(url) } }
            else if let file = await place(provider) { files.append(file) }
            else if let text = await load(provider, .plainText) { texts.append(text) }
        }
        // A page comes with its title as text, and only its address is wanted.
        let items = !files.isEmpty ? files.map { URLQueryItem(name: "file", value: $0) } : [links.first ?? texts.first].compactMap { $0 }.map { URLQueryItem(name: "text", value: $0) }
        guard !items.isEmpty else { return }
        var address = URLComponents()
        address.scheme = "pass"
        address.host = "send"
        address.queryItems = items
        if let url = address.url { NSWorkspace.shared.open(url) }
    }

    /// Finder can give a file by its number on the disk, which means nothing to somebody else.
    private func path(_ url: String) -> String? {
        guard let url = URL(string: url), url.isFileURL else { return nil }
        return ((url as NSURL).filePathURL ?? url).path
    }

    /// Where a file is, when only its content was offered.
    private func place(_ provider: NSItemProvider) async -> String? {
        guard let type = provider.registeredTypeIdentifiers.first(where: { UTType($0).map { $0.conforms(to: .data) && !$0.conforms(to: .text) && !$0.conforms(to: .url) } ?? false }) else { return nil }
        return await withCheckedContinuation { done in
            provider.loadInPlaceFileRepresentation(forTypeIdentifier: type) { url, there, _ in done.resume(returning: there ? url?.path : nil) }
        }
    }

    private func load(_ provider: NSItemProvider, _ type: UTType) async -> String? {
        guard provider.hasItemConformingToTypeIdentifier(type.identifier) else { return nil }
        return await withCheckedContinuation { done in
            provider.loadItem(forTypeIdentifier: type.identifier, options: nil) { item, _ in
                switch item {
                case let url as URL: done.resume(returning: url.absoluteString)
                case let text as String: done.resume(returning: text)
                case let data as Data: done.resume(returning: URL(dataRepresentation: data, relativeTo: nil).flatMap { type == .plainText ? nil : $0.absoluteString } ?? String(data: data, encoding: .utf8))
                default: done.resume(returning: nil)
                }
            }
        }
    }
}
