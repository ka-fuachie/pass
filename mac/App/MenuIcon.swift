import AppKit

/// The mark in the menu bar. It shows how things stand without opening anything.
final class MenuIcon {
    enum State { case on, off, sending, receiving }

    var button: NSStatusBarButton? { didSet { draw() } }
    var state = State.off { didSet { if state != oldValue { changed() } } }
    private var ticked: DispatchWorkItem?
    private var timer: Timer?
    private var step = 0.0

    /// Something arrived, on either side.
    func tick() {
        ticked?.cancel()
        let end = DispatchWorkItem { [weak self] in self?.ticked = nil; self?.draw() }
        ticked = end
        draw()
        DispatchQueue.main.asyncAfter(deadline: .now() + 2, execute: end)
    }

    private func changed() {
        timer?.invalidate()
        timer = nil
        if state == .sending || state == .receiving {
            step = 0
            let next = Timer(timeInterval: 1 / 15, repeats: true) { [weak self] _ in
                guard let self else { return }
                self.step = (self.step + 1 / 15).truncatingRemainder(dividingBy: 1)
                self.draw()
            }
            RunLoop.main.add(next, forMode: .common)
            timer = next
        }
        draw()
    }

    private var words: String {
        switch state {
        case .on: "connected"
        case .off: "not connected"
        case .sending: "sending"
        case .receiving: "receiving"
        }
    }

    private var middle: Middle {
        if ticked != nil { return .tick }
        switch state {
        case .on: return .arrow(0, 1)
        case .off: return .none
        case .sending: return .arrow(step * 12 - 6, 1)
        case .receiving: return .arrow(step * 12 - 6, -1)
        }
    }

    private func draw() {
        button?.image = Self.image(middle)
        button?.setAccessibilityLabel("Pass, " + words)
    }

    enum Middle { case none, tick, arrow(Double, Double) }

    /// Drawn on the same 24 by 24 grid as in the design.
    static func image(_ middle: Middle, side: CGFloat = 18) -> NSImage {
        let image = NSImage(size: NSSize(width: side, height: side), flipped: true) { _ in
            let scale = Double(side) / 24
            func line(_ points: [(Double, Double)]) {
                let path = NSBezierPath()
                path.lineWidth = 2 * scale
                path.lineCapStyle = .round
                path.lineJoinStyle = .round
                path.move(to: NSPoint(x: points[0].0 * scale, y: points[0].1 * scale))
                points.dropFirst().forEach { path.line(to: NSPoint(x: $0.0 * scale, y: $0.1 * scale)) }
                path.stroke()
            }
            NSColor.black.set()
            line([(4, 5), (4, 19)])
            line([(20, 5), (20, 19)])
            switch middle {
            case .none: break
            case .tick: line([(8.4, 12.2), (11, 14.8), (15.6, 9.6)])
            case .arrow(let shift, let way):
                NSGraphicsContext.saveGraphicsState()
                if shift != 0 { NSBezierPath(rect: NSRect(x: 6.4 * scale, y: 0, width: 11.2 * scale, height: Double(side))).addClip() }
                let x = { (at: Double) in 12 + way * (at - 12 + shift) }
                line([(x(8), 12), (x(16), 12)])
                line([(x(13), 9), (x(16), 12), (x(13), 15)])
                NSGraphicsContext.restoreGraphicsState()
            }
            return true
        }
        image.isTemplate = true
        return image
    }
}
