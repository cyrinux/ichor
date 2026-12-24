import SwiftUI
import IchorCore

extension View {
    /// Asks for the resync tranquility of `request`'s node (Android's TranquilityInputDialog), from
    /// its current one, and hands the request back with the typed value.
    func customTranquilityAlert(
        for request: Binding<TranquilityRequest?>, apply: @escaping (TranquilityRequest) -> Void
    ) -> some View {
        modifier(CustomTranquilityAlert(request: request, apply: apply))
    }
}

private struct CustomTranquilityAlert: ViewModifier {
    @Binding var request: TranquilityRequest?
    let apply: (TranquilityRequest) -> Void

    @State private var input = ""

    func body(content: Content) -> some View {
        content
            .alert(
                request.map { Text("Resync speed of \($0.node.label)") } ?? Text(""),
                isPresented: $request.isPresent(), presenting: request
            ) { request in
                TextField(String(localized: "Tranquility (0 to \(GarageTranquility.max))"), text: $input)
                    .keyboardType(.numberPad)
                Button("Apply") {
                    if let value = GarageTranquility.parse(input) { apply(request.with(value)) }
                }
                .disabled(GarageTranquility.parse(input) == nil)
                Button("Cancel", role: .cancel) {}
            } message: { _ in
                Text(
                    "How long Garage pauses between blocks: 0 is full speed, 2 is its default. A higher value resyncs more slowly and leaves more disk and network IO to S3 requests."
                )
            }
            .onChange(of: request?.id) { _, opened in
                guard opened != nil, let node = request?.node else { return }
                input = node.tranquility >= 0 ? String(node.tranquility) : ""
            }
    }
}
