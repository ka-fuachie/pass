import AppKit
import Network
import Security

/// The Mac's end of the connection. It finds the phone, dials it, and dials again whenever the connection goes.
/// Everything happens on its own queue. The events come on that queue too.
final class Link {
    struct Events {
        var log: (String) -> Void = { _ in }
        /// The connection, the pairing or a transfer changed. See `now`.
        var changed: () -> Void = {}
        /// Called before the phone is told that it arrived. An error means that it did not.
        var received: (Received) throws -> Void = { _ in }
        var paired: (Paired?) -> Void = { _ in }
    }

    /// How things stand, to show.
    struct Now {
        var connected = false
        var paired: Paired?
        var invitation: Invitation?
        var incoming: Progress?
        var outgoing: [Going] = []
        var failedTries = 0
        /// macOS does not let Pass onto the local network.
        var blocked = false
        /// The phone is the router, so this is its hotspot.
        var hotspot = false
    }

    struct Going: Identifiable, Equatable {
        let id: String, kind: String, label: String, state: Outgoing.State, why: String, done: Int64, total: Int64, file: URL?
    }

    let queue = DispatchQueue(label: "pass.link")
    var events = Events()
    private(set) var paired: Paired?

    private let identity: Identity
    private let name: () -> String
    private let inbox: Inbox
    private let outbox: Outbox
    private let finder: Finder
    private let monitor = NWPathMonitor()
    private var tries: [Peer] = []
    private var peer: Peer?
    private var invitation: Invitation?
    private var failedTries = 0
    private var retry: DispatchWorkItem?
    private var rounds = 0
    private var hotspot = false
    private var blocked = false { didSet { if blocked != oldValue { events.changed() } } }
    private var network = ""
    private var problem = ""
    private var seen: [String] = []

    /// `hosts` is only for the checks. Empty means that it looks for the phone itself.
    init(identity: Identity, paired: Paired?, name: @escaping () -> String, inbox: Inbox, outbox: Outbox, hosts: [String] = []) {
        (self.identity, self.paired, self.name, self.inbox, self.outbox) = (identity, paired, name, inbox, outbox)
        finder = Finder(queue: queue, fixed: hosts)
        outbox.changed = { [weak self] in self?.events.changed() }
        finder.found = { [weak self] in self?.dialNow() }
    }

    func start() {
        let center = NSWorkspace.shared.notificationCenter
        center.addObserver(forName: NSWorkspace.didWakeNotification, object: nil, queue: nil) { [weak self] _ in
            self?.queue.async { self?.woke() }
        }
        monitor.pathUpdateHandler = { [weak self] path in self?.changed(path) }
        monitor.start(queue: queue)
        queue.async { [self] in finder.start(); dialNow() }
    }

    /// Only on the queue.
    var now: Now {
        Now(connected: peer != nil, paired: paired, invitation: invitation, incoming: inbox.progress,
            outgoing: outbox.items.map { Going(id: $0.id, kind: $0.kind, label: $0.label, state: $0.state, why: $0.why, done: $0.done, total: $0.total, file: $0.sources.first?.file) },
            failedTries: failedTries, blocked: blocked, hotspot: hotspot)
    }

    // MARK: Asked from outside

    func send(_ item: Outgoing) { queue.async { [self] in outbox.add(item) } }
    func retry(_ id: String) { queue.async { [self] in outbox.retry(id) } }
    func cancel(_ id: String) {
        queue.async { [self] in
            guard inbox.progress?.id == id else { return outbox.cancel(id) }
            inbox.drop()
            peer?.send("X", ["id": id, "why": "cancelled"])
            events.changed()
        }
    }

    func forget() {
        queue.async { [self] in
            paired = nil
            events.paired(nil)
            peer?.end("forgotten")
            hangUp()
            events.changed()
        }
    }

    /// While the pairing screen shows.
    func openPairing() {
        queue.async { [self] in
            guard paired == nil, invitation == nil else { return }
            failedTries = 0
            invite()
            dialNow()
        }
    }

    func closePairing() {
        queue.async { [self] in
            guard invitation != nil else { return }
            invitation = nil
            hangUp()
            events.changed()
        }
    }

    private func invite() {
        let next = Invitation(withCode: failedTries < 3)
        invitation = next
        queue.asyncAfter(deadline: .now() + Invitation.life) { [weak self] in
            guard let self, self.invitation == next else { return }
            // Not in the middle of a try.
            if self.tries.contains(where: { $0.trying != nil }) { return self.hangUpAndInvite() }
            self.invite()
        }
        events.changed()
    }

    private func hangUpAndInvite() { hangUp(); invite(); dialNow() }

    // MARK: Dialling

    private var wanted: Bool { paired != nil || invitation != nil }

    private func changed(_ path: NWPath) {
        let text = path.status == .satisfied ? Set(path.availableInterfaces.map(\.name)).sorted().joined(separator: ", ") + " " + Finder.routers().joined(separator: ", ") : "none"
        guard text != network else { return }
        let first = network.isEmpty
        network = text
        events.log("Network: " + text)
        // The first one comes right after the start, when it is dialling already.
        if peer != nil { peer?.check() } else if !first { dialNow() }
    }

    private func woke() {
        events.log("The Mac woke up")
        // After a real sleep the old connection is gone, and waiting to find out would take long.
        if let peer, peer.silence > 3 { peer.end("the Mac slept") }
        finder.start()
        dialNow()
    }

    private func hangUp() {
        retry?.cancel()
        let old = tries
        tries = []
        old.forEach { $0.end("not needed") }
    }

    private func dialNow() {
        rounds = 0
        dial()
    }

    private func dial() {
        hangUp()
        guard wanted, peer == nil else { return }
        let places = finder.places(last: UserDefaults.standard.string(forKey: "lastHost"))
        tries = places.map { Peer($0, self) }
        tries.forEach { $0.start() }
        if places.isEmpty { note("No network to look for the phone on") }
        // Everybody at once, and whoever turns out to be the phone wins. If nobody does, again after a while.
        let round = DispatchWorkItem { [weak self] in self?.dial() }
        retry = round
        queue.asyncAfter(deadline: .now() + (places.isEmpty ? 2 : 6), execute: round)
    }

    /// Says a problem once, and not every few seconds.
    private func note(_ text: String) {
        guard text != problem else { return }
        problem = text
        events.log(text)
    }

    fileprivate func ended(_ ended: Peer, _ why: String) {
        if ended === peer {
            peer = nil
            inbox.drop()
            outbox.send = nil
            events.log("Lost the phone after \(Int(ended.age)) s: \(why)")
            events.changed()
            return dialNow()
        }
        guard let i = tries.firstIndex(where: { $0 === ended }) else { return }
        tries.remove(at: i)
        if ended.trying?.touchedCode == true || ended.wrong {
            failedTries += 1
            events.log("Pairing failed: " + why)
            return hangUpAndInvite()
        }
        if ended.connection.currentPath?.unsatisfiedReason == .localNetworkDenied { blocked = true }
        note("Could not reach \(ended.place): \(why)")
        guard tries.isEmpty, wanted, peer == nil else { return }
        retry?.cancel()
        let again = DispatchWorkItem { [weak self] in self?.dial() }
        retry = again
        rounds += 1
        queue.asyncAfter(deadline: .now() + [1, 2, 5][min(rounds, 3) - 1], execute: again)
    }

    /// The phone said hello, so it let this Mac in.
    fileprivate func hello(_ next: Peer, _ name: String) {
        guard tries.contains(where: { $0 === next }) else { return }
        problem = ""
        blocked = false
        next.keep()
        if var with = paired {
            guard next.fingerprint == with.fingerprint else { return }
            if with.name != name { with.name = name; paired = with; events.paired(with) }
            take(next)
        } else {
            retry?.cancel()
            events.log("Found a phone to pair with, \(name)")
            events.changed()
        }
    }

    private func take(_ next: Peer) {
        tries.removeAll { $0 === next }
        hangUp()
        peer = next
        if case .hostPort(let host, _) = next.connection.currentPath?.remoteEndpoint {
            let address = "\(host)"
            UserDefaults.standard.set(address, forKey: "lastHost")
            hotspot = Finder.routers().contains(String(address.prefix { $0 != "%" }))
        }
        events.log("Connected to \(next.place)")
        outbox.send = { [weak next] type, body, sent in next?.send(type, body, then: sent) }
        events.changed()
    }

    fileprivate func pairing(_ from: Peer, _ message: Fields) {
        guard paired == nil, let invitation, tries.contains(where: { $0 === from }) else { return }
        var now = from.trying ?? PairingTry(invitation, mac: identity.fingerprint, phone: from.fingerprint)
        let step = now.answer(message)
        from.trying = now
        switch step {
        case .say(let fields): from.send("K", fields)
        case .ignore: break
        case .wrong:
            from.wrong = true
            from.send("K", ["no": true]) { [weak from] in from?.end("the code was wrong") }
        case .done:
            let with = Paired(fingerprint: from.fingerprint, name: from.name)
            paired = with
            self.invitation = nil
            events.paired(with)
            events.log("Paired with \(with.name)")
            take(from)
        }
    }

    // MARK: Messages

    fileprivate func handle(_ from: Peer, _ type: Character, _ body: Data) {
        guard from === peer else { return }
        let message = (try? JSONSerialization.jsonObject(with: body)) as? Fields ?? [:]
        let id = message.text("id")
        switch type {
        case "T":
            guard let id else { return from.end("text without an id") }
            let text = message.text("text") ?? ""
            arrived(id) { Received(id: id, kind: message.text("kind") == "link" ? "link" : "text", label: text, text: text) }
        case "O":
            guard let id else { return from.end("an offer without an id") }
            if seen.contains(id) { return from.send("A", ["id": id]) }
            let no = refusing { try inbox.begin(message) }
            from.send(no == nil ? "G" : "N", no == nil ? ["id": id] : ["id": id, "why": no!])
            events.changed()
        case "F": writing { try inbox.file(message) }
        case "D": writing { try inbox.data(body) }; tell()
        case "E": writing { try inbox.fileEnd() }
        case "Z":
            guard let id, inbox.progress?.id == id else { return }
            arrived(id) { try inbox.finish(id)! }
        case "A": outbox.reply(id, .arrived)
        case "G": outbox.reply(id, .go)
        case "N": outbox.reply(id, .no(message.text("why") ?? "failed"))
        case "X":
            if let id, inbox.progress?.id == id { inbox.drop(); events.changed() } else { outbox.reply(id, .no(message.text("why") ?? "failed")) }
        default: break
        }
    }

    private var told = DispatchTime.now()
    private func tell() {
        guard DispatchTime.now() > told + 0.1 else { return }
        told = .now()
        events.changed()
    }

    /// The same thing can come twice, when the connection broke just before the phone heard that it arrived.
    private func arrived(_ id: String, _ item: () throws -> Received) {
        if !seen.contains(id) {
            if let no = refusing({ try events.received(try item()) }) {
                peer?.send("X", ["id": id, "why": no])
                return events.changed()
            }
            seen.append(id)
            if seen.count > 200 { seen.removeFirst() }
        }
        peer?.send("A", ["id": id])
        events.changed()
    }

    private func writing(_ action: () throws -> Void) {
        guard let no = refusing(action), let id = inbox.drop() else { return }
        peer?.send("X", ["id": id, "why": no])
        events.changed()
    }

    private func refusing(_ action: () throws -> Void) -> String? {
        do { try action(); return nil } catch let no as Refused {
            events.log("Refused: " + no.why)
            return no.why
        } catch {
            events.log("Could not save it: \(error)")
            return (error as? CocoaError)?.code == .fileWriteOutOfSpace ? "space" : "failed"
        }
    }

    // MARK: One connection

    fileprivate final class Peer {
        let place: NWEndpoint
        let connection: NWConnection
        private(set) var fingerprint = ""
        private(set) var name = "Phone"
        var trying: PairingTry?
        var wrong = false
        private unowned let link: Link
        private var heard = Peer.clock(), began = Peer.clock()
        private var over = false
        private var ticker: DispatchSourceTimer?

        var age: Double { Peer.clock() - began }
        var silence: Double { Peer.clock() - heard }

        /// Seconds, and unlike most clocks it goes on while the Mac sleeps.
        private static func clock() -> Double { Double(clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW)) / 1e9 }

        init(_ place: NWEndpoint, _ link: Link) {
            self.place = place
            self.link = link
            let tls = NWProtocolTLS.Options(), options = tls.securityProtocolOptions
            sec_protocol_options_set_min_tls_protocol_version(options, .TLSv13)
            sec_protocol_options_set_tls_resumption_enabled(options, false)
            if let mine = sec_identity_create(link.identity.identity) { sec_protocol_options_set_local_identity(options, mine) }
            let tcp = NWProtocolTCP.Options()
            tcp.noDelay = true
            tcp.connectionTimeout = 5
            let parameters = NWParameters(tls: tls, tcp: tcp)
            parameters.preferNoProxies = true
            let door = Door()
            sec_protocol_options_set_verify_block(options, { _, trust, answer in
                guard let self = door.peer, let chain = SecTrustCopyCertificateChain(sec_trust_copy_ref(trust).takeRetainedValue()) as? [SecCertificate],
                      let first = chain.first else { return answer(false) }
                self.fingerprint = Identity.fingerprint(first)
                let known = self.link.paired?.fingerprint
                answer(known == nil ? self.link.invitation != nil : known == self.fingerprint)
            }, link.queue)
            connection = NWConnection(to: place, using: parameters)
            door.peer = self
        }

        /// The certificate is checked before there is a connection to ask.
        private final class Door { weak var peer: Peer? }

        func start() {
            connection.stateUpdateHandler = { [weak self] state in
                guard let self, !self.over else { return }
                switch state {
                case .ready:
                    self.heard = Peer.clock()
                    self.send("H", ["version": Wire.version, "name": self.link.name()])
                    self.read()
                case .waiting(let error), .failed(let error): self.end(error.localizedDescription)
                default: break
                }
            }
            connection.start(queue: link.queue)
        }

        func end(_ why: String) {
            guard !over else { return }
            over = true
            ticker?.cancel()
            connection.stateUpdateHandler = nil
            connection.cancel()
            link.ended(self, why)
        }

        func send(_ type: Character, _ fields: Fields, then sent: @escaping () -> Void = {}) { send(type, Wire.json(fields), then: sent) }

        func send(_ type: Character, _ body: Data, then sent: @escaping () -> Void = {}) {
            guard !over else { return }
            connection.send(content: Wire.message(type, body), completion: .contentProcessed { [weak self] error in
                guard let self, !self.over else { return }
                if let error { self.end(error.localizedDescription) } else { sent() }
            })
        }

        /// Asks every five seconds whether the phone is still there.
        func keep() {
            ticker = DispatchSource.makeTimerSource(queue: link.queue)
            ticker?.schedule(deadline: .now(), repeating: 5)
            ticker?.setEventHandler { [weak self] in
                guard let self else { return }
                if self.silence > 15 { return self.end("nothing heard for \(Int(self.silence)) s") }
                self.send("P", Data([0]))
            }
            ticker?.resume()
        }

        /// The network changed. If the phone does not answer right away, it is somewhere else now.
        func check() {
            let asked = Peer.clock()
            send("P", Data([0]))
            link.queue.asyncAfter(deadline: .now() + 2) { [weak self] in
                guard let self, !self.over, self.heard < asked else { return }
                self.end("no answer after the network changed")
            }
        }

        private func read() {
            take(5) { [weak self] head in
                let length = head.dropFirst().reduce(0) { $0 << 8 | Int($1) }
                guard length <= Wire.maxBody else { self?.end("bad message"); return }
                let type = Character(UnicodeScalar(head[head.startIndex]))
                guard length > 0 else { self?.got(type, Data()); return }
                self?.take(length) { body in self?.got(type, body) }
            }
        }

        private func take(_ count: Int, _ then: @escaping (Data) -> Void) {
            connection.receive(minimumIncompleteLength: count, maximumLength: count) { [weak self] data, _, finished, error in
                guard let self, !self.over else { return }
                if let data, data.count == count { self.heard = Peer.clock(); return then(data) }
                self.end(error?.localizedDescription ?? "the phone closed it")
            }
        }

        private func got(_ type: Character, _ body: Data) {
            switch type {
            case "H":
                let message = (try? JSONSerialization.jsonObject(with: body)) as? Fields ?? [:]
                name = String((message.text("name") ?? "Phone").prefix(60))
                link.hello(self, name)
            case "K": link.pairing(self, (try? JSONSerialization.jsonObject(with: body)) as? Fields ?? [:])
            case "Q": break
            default: link.handle(self, type, body)
            }
            if !over { read() }
        }
    }
}
