package name.levis.ichor.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import name.levis.ichor.model.OVHCheck
import name.levis.ichor.model.OVHCreateSpec
import name.levis.ichor.model.OVHImageCost
import name.levis.ichor.model.OVHImageSpec
import name.levis.ichor.model.OVHOptions
import name.levis.ichor.model.ScalewayCheck
import name.levis.ichor.model.ScalewayCreateSpec
import name.levis.ichor.model.ScalewayImageCost
import name.levis.ichor.model.ScalewayImageSpec
import name.levis.ichor.model.ScalewayNetwork
import name.levis.ichor.model.ScalewayNetworkSpec
import name.levis.ichor.model.ScalewayOptions
import name.levis.ichorgo.Ichorgo

// The OVHcloud and Scaleway calls of [NodeLifecycleRepository]: tests, options, creates and image
// runs. Kept apart so the repository stays under the file-length limit.

/** What an OVHcloud service account sees and may do. Creates nothing. */
suspend fun NodeLifecycleRepository.ovhTest(credentialJson: String): OVHCheck = withContext(Dispatchers.IO) {
    TalosJson.decodeFromString(OVHCheck.serializer(), Ichorgo.ovhTest(credentialJson))
}

/** Regions, flavors and images ([credentialJson] may be empty on the demo). */
suspend fun NodeLifecycleRepository.ovhOptions(credentialJson: String): OVHOptions = call { cfg, ctx ->
    TalosJson.decodeFromString(OVHOptions.serializer(), Ichorgo.ovhOptions(cfg, ctx, credentialJson))
}

/** The IAM policy to give the service account, on [project] when known. */
suspend fun NodeLifecycleRepository.ovhPolicy(project: String): String = withContext(Dispatchers.IO) { Ichorgo.ovhServiceAccountPolicy(project) }

/** See [TalosStreams.ovhCreate]. */
fun NodeLifecycleRepository.ovhCreate(credentialJson: String, spec: OVHCreateSpec, stop: Flow<Any>): Flow<JoinEvent> =
    streams.ovhCreate(credentialJson, TalosJson.encodeToString(OVHCreateSpec.serializer(), spec), stop)

/** The cost line of an OVHcloud image run in [region]: the helper's flavor and hourly price. Creates nothing. */
suspend fun NodeLifecycleRepository.ovhImageEstimate(credentialJson: String, region: String): OVHImageCost = call { cfg, ctx ->
    TalosJson.decodeFromString(OVHImageCost.serializer(), Ichorgo.ovhImageEstimate(cfg, ctx, credentialJson, region))
}

/** See [TalosStreams.ovhImage]. */
fun NodeLifecycleRepository.ovhImage(credentialJson: String, spec: OVHImageSpec, stop: Flow<Any>): Flow<JoinEvent> =
    streams.ovhImage(credentialJson, TalosJson.encodeToString(OVHImageSpec.serializer(), spec), stop)

/** Whose Scaleway API key this is and whether it may create Instances. Creates nothing. */
suspend fun NodeLifecycleRepository.scalewayTest(credentialJson: String): ScalewayCheck = withContext(Dispatchers.IO) {
    TalosJson.decodeFromString(ScalewayCheck.serializer(), Ichorgo.scalewayTest(credentialJson))
}

/** Zones, types, images and security groups of the key's zone ([credentialJson] may be empty on the demo). */
suspend fun NodeLifecycleRepository.scalewayOptions(credentialJson: String): ScalewayOptions = call { cfg, ctx ->
    TalosJson.decodeFromString(ScalewayOptions.serializer(), Ichorgo.scalewayOptions(cfg, ctx, credentialJson))
}

/**
 * Finds or makes the guided security group ichor-nodes in the spec's zone, opened to nothing
 * but the cluster's members and (plain Talos) this phone on port 50000. Writes at Scaleway;
 * refused in the demo.
 */
suspend fun NodeLifecycleRepository.scalewayNetworkPrepare(credentialJson: String, spec: ScalewayNetworkSpec): ScalewayNetwork = call { cfg, ctx ->
    val specJson = TalosJson.encodeToString(ScalewayNetworkSpec.serializer(), spec)
    TalosJson.decodeFromString(ScalewayNetwork.serializer(), Ichorgo.scalewayNetworkPrepare(cfg, ctx, credentialJson, specJson))
}

/** The IAM policy to attach to the key's application, on [project] when known. */
suspend fun NodeLifecycleRepository.scalewayPolicy(project: String): String = withContext(Dispatchers.IO) { Ichorgo.scalewayPolicy(project) }

/** See [TalosStreams.scalewayCreate]. */
fun NodeLifecycleRepository.scalewayCreate(credentialJson: String, spec: ScalewayCreateSpec, stop: Flow<Any>): Flow<JoinEvent> =
    streams.scalewayCreate(credentialJson, TalosJson.encodeToString(ScalewayCreateSpec.serializer(), spec), stop)

/** The cost line of a Scaleway image run. Creates nothing. */
suspend fun NodeLifecycleRepository.scalewayImageEstimate(credentialJson: String, arch: String, zone: String): ScalewayImageCost = withContext(Dispatchers.IO) {
    TalosJson.decodeFromString(ScalewayImageCost.serializer(), Ichorgo.scalewayImageEstimate(credentialJson, arch, zone))
}

/** See [TalosStreams.scalewayImage]. */
fun NodeLifecycleRepository.scalewayImage(credentialJson: String, spec: ScalewayImageSpec, stop: Flow<Any>): Flow<JoinEvent> =
    streams.scalewayImage(credentialJson, TalosJson.encodeToString(ScalewayImageSpec.serializer(), spec), stop)
