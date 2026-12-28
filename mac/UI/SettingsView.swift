import SwiftUI

struct SettingsView: View {
    @ObservedObject var model: Model
    @ObservedObject var settings: Settings

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 10) {
                RoundButton(symbol: "chevron.left", name: "Back", side: 30, glyph: 13) { model.showsSettings = false }
                Text("Settings").font(.system(size: 15, weight: .bold))
            }
            .padding(EdgeInsets(top: 12, leading: 12, bottom: 4, trailing: 14))
            section("Device") {
                HStack(spacing: 11) {
                    PhoneMark(side: 18, line: 1.8).foregroundStyle(.white).frame(width: 34, height: 34).background(Color.accent, in: .circle)
                    VStack(alignment: .leading, spacing: 0) {
                        Text(model.now.paired?.name ?? "").fontWeight(.semibold).lineLimit(1)
                        Text(model.connected ? "Connected over " + (model.now.hotspot ? "hotspot" : "Wi-Fi") : "Not connected").font(.system(size: 12)).foregroundStyle(model.connected ? Color.dim : .bad)
                    }
                    Spacer(minLength: 0)
                    Button { model.forget() } label: {
                        Text("Forget").font(.system(size: 12, weight: .medium)).padding(.horizontal, 12).frame(height: 28).background(Color.fill(0.14), in: .capsule)
                    }
                    .buttonStyle(Pressed())
                }
                .padding(EdgeInsets(top: 10, leading: 12, bottom: 10, trailing: 10))
            }
            section("When something arrives") {
                toggle("Open links", $settings.openLinks)
                line
                toggle("Copy text", $settings.copyText)
                line
                toggle("Play a sound", $settings.sound)
            }
            section("General") {
                row("Save files to", choose) {
                    HStack(spacing: 3) { Text(settings.folder.lastPathComponent).lineLimit(1); Image(systemName: "chevron.right").font(.system(size: 10, weight: .semibold)) }.foregroundStyle(Color.dim)
                }
                line
                HStack { Text("Send clipboard"); Spacer(); Text("⌥⌘S").foregroundStyle(Color.dim) }.padding(.horizontal, 12).frame(height: 38)
                line
                toggle("Open at login", $settings.atLogin)
                line
                row("Clear received", model.clearReceived) { EmptyView() }.disabled(model.received.isEmpty).opacity(model.received.isEmpty ? 0.5 : 1)
                line
                row("Quit Pass", { NSApp.terminate(nil) }) { Text(version).foregroundStyle(Color.dim) }
            }
        }
        .padding(.bottom, 12)
    }

    private var version: String { Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "" }
    private var line: some View { Rectangle().fill(Color.fill(0.12)).frame(height: 1).padding(.horizontal, 12) }

    private func section(_ name: String, @ViewBuilder _ rows: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            Heading(name).padding(.top, 14)
            VStack(spacing: 0, content: rows).background(Color.fill(0.1), in: .rect(cornerRadius: 13)).padding(.horizontal, 10)
        }
    }

    private func toggle(_ name: String, _ on: Binding<Bool>) -> some View {
        Toggle(isOn: on) { Text(name).frame(maxWidth: .infinity, alignment: .leading) }.toggleStyle(.switch).controlSize(.small).accessibilityLabel(name).tint(Color.accent).padding(.horizontal, 12).frame(height: 38)
    }

    private func row(_ name: String, _ action: @escaping () -> Void, @ViewBuilder _ end: () -> some View) -> some View {
        Button(action: action) { HStack { Text(name); Spacer(); end() }.padding(.horizontal, 12).frame(height: 38).contentShape(.rect) }.buttonStyle(Pressed())
    }

    private func choose() {
        let panel = NSOpenPanel()
        panel.canChooseFiles = false
        panel.canChooseDirectories = true
        panel.canCreateDirectories = true
        panel.directoryURL = settings.folder
        panel.prompt = "Save here"
        NSApp.activate()
        panel.begin { if $0 == .OK, let url = panel.url { settings.folder = url } }
    }
}
