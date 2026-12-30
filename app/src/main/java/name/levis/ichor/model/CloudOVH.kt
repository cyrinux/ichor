package name.levis.ichor.model

import kotlinx.serialization.Serializable

// Mirrors go/ichorgo/cloud_ovh.go.

/** A service account, sealed on the device; what the core gets per call. */
@Serializable
data class OVHCredential(
    val endpoint: String = "eu",
    val clientId: String = "",
    val clientSecret: String = "",
    val project: String = "",
)

/** What a service account sees and may do; [checked] is false when the right could not be told. */
@Serializable
data class OVHCheck(
    val project: String = "",
    val projects: List<String> = emptyList(),
    val canCreate: Boolean = false,
    val checked: Boolean = false,
)

/** What an instance can be created from; prices before tax, in [currency], empty without the catalog. */
@Serializable
data class OVHOptions(
    val project: String = "",
    val currency: String = "",
    val regions: List<String> = emptyList(),
    val flavors: List<OVHFlavor> = emptyList(),
    val images: List<OVHImage> = emptyList(),
)

@Serializable
data class OVHFlavor(
    val id: String = "",
    val name: String = "",
    val region: String = "",
    val vcpus: Int = 0,
    val ramGB: Int = 0,
    val diskGB: Int = 0,
    val hourly: String = "",
)

@Serializable
data class OVHImage(
    val id: String = "",
    val name: String = "",
    val region: String = "",
    val private: Boolean = false,
    val talos: Boolean = false,
)

/** StartOVHCreate's specJSON. Never holds the account. */
@Serializable
data class OVHCreateSpec(
    val region: String,
    val flavorId: String,
    val imageId: String,
    val hostname: String,
    val role: String = "",
    val templateNode: String = "",
    val installDisk: String = "",
    /** On Omni, the labels to sign into the join token (omniLabelsJson); "" for none. */
    val labelsJson: String = "",
)

/** StartOVHImage's specJSON. The image's URL comes from the template, never from here. */
@Serializable
data class OVHImageSpec(
    val templateNode: String = "",
    val region: String = "",
    /** "" for the core's cheapest Linux flavor of the region with a disk of at least 10 GB. */
    val flavorId: String = "",
    /** "" for talos-<version>-<schematic12>. */
    val name: String = "",
)

/** The cost line of an OVHcloud image run: the helper's [flavor] and its [hourly] price before tax ("" when unknown). */
@Serializable
data class OVHImageCost(
    val flavor: String = "",
    val hourly: String = "",
    val currency: String = "",
    val region: String = "",
)

/** What a finished Talos image run at OVHcloud reports: the snapshot, listed with the images. */
@Serializable
data class OVHImageResult(
    override val imageId: String = "",
    override val name: String = "",
    val region: String = "",
    val sizeGB: Double = 0.0,
    val created: String = "",
) : MadeImage

/** "0.0099 EUR": the helper's hourly price before tax; null when the catalog did not answer. */
val OVHImageCost.hourlyPrice: String?
    get() = hourly.takeIf { it.isNotBlank() }?.let { if (currency.isBlank()) it else "$it $currency" }

/** The make-image row goes first: [region] lists no Talos image. */
fun OVHOptions.needsTalosImage(region: String): Boolean = imagesIn(region).none { it.talos }

/** The flavors of [region], smallest first as the core lists them. */
fun OVHOptions.flavorsIn(region: String): List<OVHFlavor> = flavors.filter { it.region == region }

/** The images of [region], Talos ones first as the core lists them. */
fun OVHOptions.imagesIn(region: String): List<OVHImage> = images.filter { it.region == region }
