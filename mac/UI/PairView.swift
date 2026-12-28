import CoreImage.CIFilterBuiltins
import SwiftUI

struct PairView: View {
    @ObservedObject var model: Model

    var body: some View {
        VStack(spacing: 18) {
            if let invitation = model.now.invitation {
                Code(text: invitation.qr).frame(width: 176, height: 176).padding(14).background(.white, in: .rect(cornerRadius: 20))
                    .accessibilityElement().accessibilityLabel("QR code to scan with the phone")
                VStack(spacing: 3) {
                    Text("Scan with your phone").font(.system(size: 17, weight: .bold))
                    Text("Open Pass on the phone and point it here.").foregroundStyle(Color.dim)
                }
                if invitation.code.isEmpty {
                    Text("Three wrong codes. Scan instead, or close this and open it again for a new one.").font(.system(size: 12)).foregroundStyle(Color.bad).multilineTextAlignment(.center)
                } else {
                    HStack(spacing: 7) {
                        ForEach(Array(invitation.code.enumerated()), id: \.offset) { _, digit in
                            Text(String(digit)).font(.system(size: 18, weight: .semibold)).frame(width: 36, height: 42).background(.white.opacity(0.14), in: .rect(cornerRadius: 10))
                        }
                    }
                    .accessibilityElement(children: .ignore).accessibilityLabel("Code " + invitation.code.map(String.init).joined(separator: " "))
                    Text(model.now.failedTries > 0 ? "That code was wrong. Type this new one" : "Or type this code on the phone").font(.system(size: 12))
                        .foregroundStyle(model.now.failedTries > 0 ? Color.bad : .dim).multilineTextAlignment(.center).padding(.top, -8)
                }
                if model.now.blocked { Blocked().padding(.horizontal, -10) }
            } else { ProgressView().controlSize(.small).frame(height: 340) }
        }
        .padding(.horizontal, 22).padding(.vertical, 24).frame(maxWidth: .infinity)
    }
}

/// The squares of a QR code, drawn sharp at any size.
struct Code: View {
    let text: String

    var body: some View {
        if let image = Self.image(text) { Image(decorative: image, scale: 1).interpolation(.none).resizable() }
    }

    static func image(_ text: String) -> CGImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let image = filter.outputImage else { return nil }
        // The filter leaves one white square around it, and the card has room enough.
        return CIContext().createCGImage(image, from: image.extent.insetBy(dx: 1, dy: 1))
    }
}
