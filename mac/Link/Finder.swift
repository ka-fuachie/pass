import Foundation
import Network
import SystemConfiguration

/// Where the phone could be.
final class Finder {
    /// Called when a new place turned up.
    var found: () -> Void = {}
    private var browser: NWBrowser?
    private var announced: [NWEndpoint] = []
    private let queue: DispatchQueue
    private let fixed: [String]

    init(queue: DispatchQueue, fixed: [String]) {
        self.queue = queue
        self.fixed = fixed
    }

    func start() {
        guard fixed.isEmpty else { return }
        browser?.cancel()
        let next = NWBrowser(for: .bonjour(type: "_pass._tcp", domain: nil), using: NWParameters())
        browser = next
        next.browseResultsChangedHandler = { [weak self] results, _ in
            guard let self else { return }
            let before = self.announced
            self.announced = results.map(\.endpoint)
            if self.announced.contains(where: { !before.contains($0) }) { self.found() }
        }
        next.stateUpdateHandler = { [weak self, weak next] state in
            // It does not recover by itself, for example after the network was turned off.
            guard case .failed = state, let self, let next, self.browser === next else { return }
            self.queue.asyncAfter(deadline: .now() + 5) { [weak self] in self?.start() }
        }
        next.start(queue: queue)
    }

    /// On the phone's hotspot the router is the phone, so that comes first.
    func places(last: String?) -> [NWEndpoint] {
        let hosts = fixed.isEmpty ? Self.routers() + [last].compactMap { $0 } : fixed
        var places: [NWEndpoint] = []
        for host in hosts {
            let place = NWEndpoint.hostPort(host: NWEndpoint.Host(host), port: NWEndpoint.Port(rawValue: Wire.port)!)
            if !places.contains(place) { places.append(place) }
        }
        return places + announced
    }

    static func routers() -> [String] {
        guard let store = SCDynamicStoreCreate(nil, "pass" as CFString, nil, nil) else { return [] }
        let services = SCDynamicStoreCopyKeyList(store, "State:/Network/Service/[^/]+/IPv4" as CFString) as? [String] ?? []
        var found: [String] = []
        for key in ["State:/Network/Global/IPv4"] + services {
            let value = SCDynamicStoreCopyValue(store, key as CFString) as? [String: Any]
            if let router = value?["Router"] as? String, !found.contains(router) { found.append(router) }
        }
        return found
    }
}
