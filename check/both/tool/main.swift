// The Mac's connection without the app, told what to do line by line. check/Both.kt runs it against the phone's.
import Foundation

setvbuf(stdout, nil, _IOLBF, 0)
let folder = URL(fileURLWithPath: CommandLine.arguments[1])
let downloads = folder.appendingPathComponent("Downloads")
try FileManager.default.createDirectory(at: downloads, withIntermediateDirectories: true)

func say(_ words: String...) { print(words.map { $0.replacingOccurrences(of: "\n", with: "\\n") }.joined(separator: "\t")) }

let pairFile = folder.appendingPathComponent("paired.json")
let outbox = Outbox(saved: folder.appendingPathComponent("outbox.json"))
outbox.left = { item, arrived in say(arrived ? "sent" : "dropped", item.label) }
let link = Link(identity: try Identity.loadOrCreate(in: folder), paired: try? JSONDecoder().decode(Paired.self, from: Data(contentsOf: pairFile)),
                name: { "Test Mac" }, inbox: Inbox(downloads: { downloads }, images: folder.appendingPathComponent("images")), outbox: outbox, hosts: ["127.0.0.1"])
var last = Link.Now()
link.events.log = { say("log", $0) }
link.events.paired = { if let it = $0 { try! JSONEncoder().encode(it).write(to: pairFile); say("paired", it.name) } else { try? FileManager.default.removeItem(at: pairFile); say("unpaired") } }
link.events.received = { say("received", $0.kind, $0.text ?? $0.files.map(\.path).joined(separator: ":")) }
link.events.changed = {
    let now = link.now
    if now.connected != last.connected { say(now.connected ? "connected" : "disconnected") }
    if now.invitation != last.invitation { if let it = now.invitation { say("invitation", it.qr, it.code) } }
    for item in now.outgoing where item.state != last.outgoing.first(where: { $0.id == item.id })?.state { say(item.state.rawValue, item.label, item.why) }
    if let it = now.incoming, last.incoming == nil { say("incoming", it.label) }
    last = now
}
link.start()
say("ready")
DispatchQueue.global().async {
    while let line = readLine() {
        let words = line.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
        switch words[0] {
        case "pair": link.openPairing()
        case "text": link.send(Outgoing(kind: "text", label: String(words[1].prefix(40)), text: words[1]))
        case "files": link.send(Outgoing(files: words.dropFirst().map { URL(fileURLWithPath: $0) })!)
        case "image": link.send(Outgoing(image: URL(fileURLWithPath: words[1]), label: "Image"))
        case "cancel": link.queue.async { if let id = link.now.outgoing.first?.id ?? link.now.incoming?.id { link.cancel(id) } }
        case "retry": link.queue.async { if let id = link.now.outgoing.first?.id { link.retry(id) } }
        case "forget": link.forget()
        default: say("unknown", line)
        }
    }
    exit(0)
}
dispatchMain()
