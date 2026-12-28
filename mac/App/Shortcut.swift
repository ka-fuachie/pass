import Carbon.HIToolbox
import Foundation

/// ⌥⌘S from anywhere. This old way is the only one that needs no permission.
final class Shortcut {
    private var key: EventHotKeyRef?
    private var handler: EventHandlerRef?
    private let pressed: () -> Void

    init(_ pressed: @escaping () -> Void) {
        self.pressed = pressed
        var kind = EventTypeSpec(eventClass: OSType(kEventClassKeyboard), eventKind: UInt32(kEventHotKeyPressed))
        InstallEventHandler(GetApplicationEventTarget(), { _, _, me in
            let shortcut = Unmanaged<Shortcut>.fromOpaque(me!).takeUnretainedValue()
            DispatchQueue.main.async { shortcut.pressed() }
            return noErr
        }, 1, &kind, Unmanaged.passUnretained(self).toOpaque(), &handler)
        let status = RegisterEventHotKey(UInt32(kVK_ANSI_S), UInt32(optionKey | cmdKey), EventHotKeyID(signature: 0x50415353, id: 1), GetApplicationEventTarget(), 0, &key)
        if status != noErr { Log.add("⌥⌘S is taken by another app: \(status)") }
    }
}
