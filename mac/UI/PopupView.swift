import SwiftUI

struct PopupView: View {
    @ObservedObject var model: Model
    /// Tells the window how high to be.
    var resized: (CGFloat) -> Void = { _ in }

    static let width = 320.0

    var body: some View {
        ZStack(alignment: .top) {
            Group {
                if let problem = model.problem { Problem(text: problem) }
                else if model.now.paired == nil { PairView(model: model) }
                else if model.showsSettings { SettingsView(model: model, settings: model.settings) }
                else { ListView(model: model) }
            }
            .blur(radius: model.drag == .none ? 0 : 5)
            .fixedSize(horizontal: false, vertical: true)
            .background(GeometryReader { size in Color.clear.onChange(of: size.size.height, initial: true) { _, height in resized(height) } })
            if model.drag != .none { DropHint(model: model) }
        }
        .frame(width: Self.width, alignment: .top)
        .font(.system(size: 13)).foregroundStyle(.primary)
        .animation(.easeOut(duration: 0.2), value: model.drag)
    }
}

/// The list stays where it is, behind the phone.
private struct DropHint: View {
    @ObservedObject var model: Model

    var body: some View {
        let over = if case .over = model.drag { true } else { false }
        ZStack {
            (over ? Color.both(NSColor(red: 12 / 255, green: 38 / 255, blue: 72 / 255, alpha: 0.84), NSColor(red: 212 / 255, green: 231 / 255, blue: 1, alpha: 0.88))
                : Color.both(NSColor(red: 24 / 255, green: 27 / 255, blue: 36 / 255, alpha: 0.78), NSColor(red: 246 / 255, green: 247 / 255, blue: 250 / 255, alpha: 0.82)))
                .clipShape(.rect(cornerRadius: PopupPanel.corner, style: .continuous))
            VStack(spacing: 0) {
                PhoneMark(side: 44).padding(.bottom, 14)
                Text("Drop to send").font(.system(size: 20, weight: .bold))
                Text(line).foregroundStyle(Color.dim).lineLimit(1).truncationMode(.middle).padding(.top, 2).padding(.horizontal, 24)
            }
        }
        .overlay { RoundedRectangle(cornerRadius: PopupPanel.corner, style: .continuous).strokeBorder(Color.accent, lineWidth: over ? 2.5 : 0) }
        .transition(.opacity)
    }

    private var line: String {
        let phone = model.now.paired?.name ?? "your phone"
        if case .over(let what) = model.drag { return "\(what) to \(phone)" }
        return "To \(phone)"
    }
}

private struct Problem: View {
    let text: String
    var body: some View {
        VStack(spacing: 6) {
            Image(systemName: "exclamationmark.triangle").font(.system(size: 26))
            Text(text).multilineTextAlignment(.center).textSelection(.enabled)
        }
        .padding(28).frame(maxWidth: .infinity)
    }
}

private struct ListView: View {
    @ObservedObject var model: Model

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                VStack(alignment: .leading, spacing: 0) {
                    Text(model.now.paired?.name ?? "").font(.system(size: 15, weight: .bold)).lineLimit(1)
                    Text(model.connected ? "Connected" : "Not connected").font(.system(size: 12)).foregroundStyle(model.connected ? Color.dim : .bad)
                }
                Spacer(minLength: 8)
                RoundButton(symbol: "switch.2", name: "Settings", side: 30, glyph: 14) { model.showsSettings = true }
            }
            .padding(EdgeInsets(top: 14, leading: 18, bottom: 12, trailing: 14))
            if model.now.blocked, !model.connected { Blocked() }
            if let clip = model.clip { ClipLine(clip: clip, model: model).padding(.horizontal, 10).padding(.bottom, 8) }
            ForEach(model.now.outgoing) { item in
                if item.state == .sending { Late(id: item.id, model: model) { due in if due { GoingRow(item: item, model: model) } } } else { GoingRow(item: item, model: model) }
            }
            Late(id: model.now.incoming?.id, model: model) { due in ReceivedList(coming: due ? model.now.incoming.flatMap { one in model.received.contains { $0.id == one.id } ? nil : one } : nil, model: model) }
        }
        .animation(.easeOut(duration: 0.18), value: model.now.outgoing.map(\.id))
        .animation(.easeOut(duration: 0.18), value: model.received.first?.id)
    }
}

/// What arrives has its place in the list from the start, and keeps it.
private struct ReceivedList: View {
    let coming: Progress?
    @ObservedObject var model: Model

    var body: some View {
        if model.received.isEmpty, coming == nil { Empty() } else {
            VStack(spacing: 0) {
                Heading("Received").padding(.top, 4).padding(.bottom, 5)
                TimelineView(.periodic(from: .now, by: 20)) { time in
                    ScrollView {
                        LazyVStack(spacing: 0) {
                            if let coming { ComingRow(item: coming, model: model) }
                            ForEach(model.received) { EntryRow(entry: $0, now: max(time.date, Date()), model: model) }
                        }
                        .padding(.horizontal, 10)
                    }
                    .frame(height: min(Double(model.received.count + (coming == nil ? 0 : 1)), 7.5) * 52).scrollBounceBehavior(.basedOnSize)
                }
                .padding(.bottom, 10)
            }
        }
    }
}

/// macOS asks once whether Pass may use the local network. After a no, only its settings can change that.
struct Blocked: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("macOS keeps Pass off the local network, so it can’t find your phone.").fixedSize(horizontal: false, vertical: true)
            Button("Open System Settings") { NSWorkspace.shared.open(URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_LocalNetwork")!) }
        }
        .padding(12).frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.badBack, in: .rect(cornerRadius: 14)).padding(.horizontal, 10).padding(.bottom, 8)
    }
}

/// What is copied, ready to go. The size never gets cut off, the name does.
private struct ClipLine: View {
    let clip: Clip
    @ObservedObject var model: Model

    var body: some View {
        let file = !["text", "link"].contains(clip.kind)
        HStack(spacing: 10) {
            if file { Tile(kind: clip.kind, name: clip.label, side: 34, picture: clip.picture) }
            VStack(alignment: .leading, spacing: 0) {
                Text("Clipboard").font(.system(size: 11)).foregroundStyle(Color.dim)
                HStack(spacing: 8) {
                    Text(clip.label).fontWeight(.medium).lineLimit(1).truncationMode(.tail)
                    if let size = clip.size { Text(bytes(size)).foregroundStyle(Color.dim).fixedSize() }
                }
            }
            Spacer(minLength: 0)
            RoundButton(symbol: model.sentClip ? "checkmark" : "arrow.right", name: "Send clipboard to \(model.now.paired?.name ?? "phone")", side: 32, glyph: 14, back: .accent, ink: .white) { model.sendClip() }
        }
        .padding(EdgeInsets(top: 10, leading: file ? 10 : 14, bottom: 10, trailing: 10)).frame(minHeight: 55)
        .background(Color.fill(0.11), in: .rect(cornerRadius: 14))
    }
}

/// Says whether something has been moving for half a second. A row for what is there in no time would only make the list jump.
/// It counts from when it began, and not from when it is first shown here.
private struct Late<Content: View>: View {
    let id: String?
    @ObservedObject var model: Model
    @ViewBuilder let content: (_ due: Bool) -> Content
    @State private var seen: String?

    var body: some View {
        let left = id.flatMap { model.began[$0] }.map { 0.5 + $0.timeIntervalSinceNow } ?? 0
        content(id != nil && (seen == id || left <= 0 || Shots.taking))
            .task(id: id) {
                if left > 0 { try? await Task.sleep(for: .seconds(left)) }
                if !Task.isCancelled { seen = id }
            }
    }
}

private struct Bar: View {
    let part: Double
    var body: some View {
        GeometryReader { size in
            ZStack(alignment: .leading) {
                Capsule().fill(Color.fill(0.2))
                Capsule().fill(Color.accent).frame(width: max(4, size.size.width * min(max(part, 0), 1)))
            }
        }
        .frame(height: 4).animation(.linear(duration: 0.15), value: part)
        // Only its length moves. Where it is belongs to the row, or it would fly in from somewhere else.
        .geometryGroup()
    }
}

private struct MovingRow: View {
    let kind: String, label: String, file: URL?, part: Double, way: Tile.Way
    let cancel: () -> Void

    var body: some View {
        HStack(spacing: 11) {
            Tile(kind: kind, name: label, file: file, way: way)
            VStack(spacing: 7) {
                HStack(spacing: 8) {
                    Text(label).fontWeight(.medium).lineLimit(1)
                    Spacer(minLength: 0)
                    Text("\(Int(part * 100))%").foregroundStyle(Color.dim).monospacedDigit()
                }
                Bar(part: part)
            }
            RoundButton(symbol: "xmark", name: "Cancel", side: 26, glyph: 10, action: cancel)
        }
        .padding(.horizontal, 8).frame(height: 52)
        .accessibilityElement(children: .contain)
    }
}

private struct ComingRow: View {
    let item: Progress
    @ObservedObject var model: Model
    var body: some View { MovingRow(kind: item.kind, label: item.label, file: nil, part: item.total > 0 ? Double(item.done) / Double(item.total) : 0, way: .down) { model.cancel(item.id) } }
}

private struct GoingRow: View {
    let item: Link.Going
    @ObservedObject var model: Model

    var body: some View {
        if item.state == .sending {
            // Text is there before a bar could show.
            if item.total > 0 { MovingRow(kind: item.kind, label: item.label, file: item.file, part: Double(item.done) / Double(item.total), way: .up) { model.cancel(item.id) }.padding(.horizontal, 10).padding(.bottom, 6) }
        } else {
            let failed = item.state == .failed
            HStack(spacing: 11) {
                Tile(kind: item.kind, name: item.label, file: item.file)
                VStack(alignment: .leading, spacing: 0) {
                    Text(item.label).fontWeight(.medium).lineLimit(1)
                    Text(why).font(.system(size: 12)).foregroundStyle(failed ? Color.bad : .dim).lineLimit(1)
                }
                Spacer(minLength: 0)
                if failed { RoundButton(symbol: "arrow.clockwise", name: "Retry", glyph: 12, back: .primary, ink: .paper) { model.retry(item.id) } }
                RoundButton(symbol: "xmark", name: failed ? "Remove" : "Cancel", glyph: 11) { model.cancel(item.id) }
            }
            .padding(.horizontal, 8).frame(minHeight: 52)
            .background(failed ? Color.badBack : Color.fill(0.06), in: .rect(cornerRadius: 12))
            .padding(.horizontal, 10).padding(.bottom, 6)
        }
    }

    private var why: String {
        if item.state == .waiting { return "Waiting for \(model.now.paired?.name ?? "your phone")" }
        switch item.why {
        case "space": return "No space on the phone"
        case "cancelled": return "Stopped on the phone"
        case "gone": return "The file is gone"
        default: return "Didn’t send"
        }
    }
}

private struct EntryRow: View {
    let entry: Entry
    let now: Date
    @ObservedObject var model: Model
    @State private var did: String?
    @State private var hovers = false

    var body: some View {
        let hot = model.fresh == entry.id
        Button {
            let said = model.use(entry)
            did = said
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { if did == said { did = nil } }
        } label: {
            HStack(spacing: 11) {
                Tile(kind: entry.kind, name: entry.label, file: entry.files.count == 1 ? entry.files[0] : nil)
                VStack(alignment: .leading, spacing: 0) {
                    Text(entry.label).fontWeight(.medium).lineLimit(1)
                    Text(did ?? entry.about(now)).font(.system(size: 12)).foregroundStyle(Color.dim).lineLimit(1)
                }
                Spacer(minLength: 0)
                Image(systemName: did != nil ? "checkmark" : symbol).font(.system(size: 11, weight: .medium)).frame(width: 28, height: 28)
                    .foregroundStyle(did != nil || hot ? Color.white : .primary)
                    .background(did != nil || hot ? Color.accent : Color.fill(0.16), in: .circle)
            }
            .padding(.horizontal, 8).frame(height: 52).background(Color.fill(hot ? 0.12 : hovers ? 0.07 : 0), in: .rect(cornerRadius: 12)).contentShape(.rect)
        }
        .buttonStyle(Pressed()).onHover { hovers = $0 }
        .accessibilityLabel("\(verb) \(entry.label), \(entry.about(now))")
    }

    private var symbol: String { switch entry.kind { case "text", "image": "doc.on.doc"; case "link": "arrow.up.right"; default: "folder" } }
    private var verb: String { switch entry.kind { case "text", "image": "Copy"; case "link": "Open"; default: "Show" } }
}

private struct Empty: View {
    var body: some View {
        VStack(spacing: 14) {
            ZStack {
                Tile(kind: "text", name: "", side: 40).rotationEffect(.degrees(-10)).offset(x: -28, y: 1)
                Tile(kind: "link", name: "", side: 40).rotationEffect(.degrees(10)).offset(x: 28, y: 1)
                Tile(kind: "image", name: "", side: 42).shadow(color: .black.opacity(0.35), radius: 6, y: 4)
            }
            VStack(spacing: 3) {
                Text("Ready to receive").font(.system(size: 15, weight: .bold))
                Text("Share anything from your phone and pick this Mac.").foregroundStyle(Color.dim).multilineTextAlignment(.center).frame(width: 200)
            }
        }
        .frame(maxWidth: .infinity).frame(height: 214)
    }
}
