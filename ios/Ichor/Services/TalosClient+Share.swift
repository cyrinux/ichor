import Foundation
import Ichorgo
import IchorCore

extension TalosClient {
    /// The QR codes that carry `context` to another phone: its context alone, with its
    /// credentials, from the talosconfig `talos` or (a cluster added from one) the kubeconfig
    /// `kube`. Never logged.
    static func clusterShareCodes(talos: String?, kube: String?, context: ContextSummary) async throws
        -> ShareCodes
    {
        let isKube = context.isKube
        let stored = (isKube ? kube : talos) ?? ""
        let name = context.name
        let json = try await run { error -> String in
            let yaml =
                isKube
                ? IchorgoExportKubeContext(stored, name, error)
                : IchorgoExportTalosContext(stored, name, error)
            // A failed export leaves its error set: run throws it.
            if let error, error.pointee != nil { return "" }
            return IchorgoQRShareCodes(yaml, error)
        }
        return try ShareCodes(json: json)
    }
}
