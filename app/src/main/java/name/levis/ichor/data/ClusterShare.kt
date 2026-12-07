package name.levis.ichor.data

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import name.levis.ichor.model.isKube
import name.levis.ichorgo.Ichorgo

/**
 * The texts of the QR codes that carry the cluster [context] of [stored] to another phone, whose
 * import scanner reads them: one code, or parts it collects in any order. Its context alone, with
 * its credentials: never logged, shown only on a screen that blocks screenshots. Call off the main thread.
 */
fun clusterShareCodes(
    stored: StoredConfig,
    context: String,
    exportTalos: (String, String) -> String = Ichorgo::exportTalosContext,
    exportKube: (String, String) -> String = Ichorgo::exportKubeContext,
    codes: (String) -> String = Ichorgo::qrShareCodes,
): List<String> {
    val cluster = stored.summary.contexts.firstOrNull { it.name == context } ?: throw NoConfigException()
    val yaml = if (cluster.isKube) exportKube(stored.kubeYaml, context) else exportTalos(stored.talosYaml, context)
    return TalosJson.decodeFromString(ListSerializer(String.serializer()), codes(yaml))
}
