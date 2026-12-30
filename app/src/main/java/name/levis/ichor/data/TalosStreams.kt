package name.levis.ichor.data

import name.levis.ichor.ui.goErrorText
import name.levis.ichorgo.EtcdFixListener
import name.levis.ichorgo.EtcdRecoverListener
import name.levis.ichorgo.EventListener
import name.levis.ichorgo.HealthListener
import name.levis.ichorgo.ImagePullListener
import name.levis.ichorgo.JoinListener
import name.levis.ichorgo.JoinRun
import name.levis.ichorgo.NetToolListener
import name.levis.ichorgo.SnapshotListener
import name.levis.ichorgo.Ichorgo
import name.levis.ichor.model.TalosEvent
import name.levis.ichor.model.EtcdFixProgress
import name.levis.ichor.model.EtcdRecoverProgress
import name.levis.ichor.model.ImagePullNamespace
import name.levis.ichor.model.ImagePullProgress
import name.levis.ichor.model.JoinProgress
import name.levis.ichor.model.SnapshotEncryption
import name.levis.ichor.model.NetTool
import name.levis.ichor.model.NetToolEvent
import name.levis.ichor.model.NetToolOptions
import name.levis.ichor.model.NetToolResult
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Events streamed by the cluster health check. */
sealed interface HealthEvent {
    data class Progress(val node: String, val message: String) : HealthEvent
    data class Done(val error: String?) : HealthEvent
}

/** Events streamed by an etcd snapshot download. */
sealed interface SnapshotEvent {
    data class Progress(val bytes: Long) : SnapshotEvent
    data class Done(val path: String, val size: Long, val sha256: String) : SnapshotEvent
    data class Failed(val message: String) : SnapshotEvent
}

/** The NOSPACE fix's progress, then its end: [Done.error] null when it succeeded. */
/** A recovery's progress, then its end: [Done.error] null when etcd runs again. */
sealed interface EtcdRecoverEvent {
    data class Progress(val progress: EtcdRecoverProgress) : EtcdRecoverEvent
    data class Done(val error: String?) : EtcdRecoverEvent
}

sealed interface EtcdFixEvent {
    data class Progress(val progress: EtcdFixProgress) : EtcdFixEvent
    data class Done(val error: String?) : EtcdFixEvent
}

/** An image pull's per-node progress, then its end: [Done.error] null when every node pulled it. */
sealed interface ImagePullEvent {
    data class Progress(val progress: ImagePullProgress) : ImagePullEvent
    data class Done(val error: String?) : ImagePullEvent
}

/** A node join's steps, then its end: [Done.address] the joined node's, [Done.error] null when it joined. */
sealed interface JoinEvent {
    data class Progress(val progress: JoinProgress) : JoinEvent
    data class Done(val address: String, val error: String?) : JoinEvent
}

/** Items of a live stream (events, followed log). [Done] ends it; [error] null when cancelled. */
sealed interface StreamItem<out T> {
    data class Item<T>(val value: T) : StreamItem<T>
    data class Done(val error: String?) : StreamItem<Nothing>
}

/**
 * The Go core's live streams (events, followed logs, the health check, an etcd snapshot) as
 * flows: cancelling the collector cancels the run. [TalosRepository] exposes them.
 */
internal class TalosStreams(private val configs: ConfigRepository) {
    fun events(nodes: List<String>, tail: Int): Flow<StreamItem<TalosEvent>> = callbackFlow {
        val stored = configs.forCall()
        val run = Ichorgo.startEvents(
            stored.yaml,
            stored.activeContext,
            nodes.joinToString(","),
            tail.toLong(),
            object : EventListener {
                override fun onEvent(json: String) {
                    runCatching { TalosJson.decodeFromString(TalosEvent.serializer(), json) }
                        .onSuccess { trySend(StreamItem.Item(it)) }
                }

                override fun onDone(errMessage: String) {
                    trySend(StreamItem.Done(errMessage.ifEmpty { null }?.let(::goErrorText)))
                    close()
                }
            },
        )
        awaitClose { run.cancel() }
    }.buffer(Channel.UNLIMITED)

    fun followLogs(node: String, service: String?, tailLines: Int): Flow<StreamItem<String>> = logFollowFlow { listener ->
        val stored = configs.forCall()
        Ichorgo.startLogFollow(
            stored.yaml,
            stored.activeContext,
            node,
            service.orEmpty(),
            tailLines.toLong(),
            listener,
        )
    }

    fun followContainerLogs(node: String, namespace: String, containerId: String, tailLines: Int): Flow<StreamItem<String>> = logFollowFlow { listener ->
        val stored = configs.forCall()
        Ichorgo.startContainerLogFollow(
            stored.yaml,
            stored.activeContext,
            node,
            namespace,
            containerId,
            tailLines.toLong(),
            listener,
        )
    }

    fun followVmLogs(node: String, vm: String, tailLines: Int): Flow<StreamItem<String>> = logFollowFlow { listener ->
        val stored = configs.forCall()
        Ichorgo.startNodeVMLogFollow(stored.yaml, stored.activeContext, node, vm, tailLines.toLong(), listener)
    }

    /**
     * StartNodeNetTool: [tool] against [target] from [node], in a privileged netshoot container
     * (os:admin). Output lines as they come, then the parsed result. Closing the flow cancels it.
     */
    fun netTool(node: String, tool: NetTool, target: String, options: NetToolOptions): Flow<NetToolEvent> = callbackFlow {
        val stored = configs.forCall()
        val listener = object : NetToolListener {
            override fun onOutput(line: String) {
                trySend(NetToolEvent.Line(line))
            }

            override fun onDone(resultJSON: String, errMessage: String) {
                val event = if (errMessage.isNotEmpty()) {
                    NetToolEvent.Failed(goErrorText(errMessage))
                } else {
                    runCatching { TalosJson.decodeFromString(NetToolResult.serializer(), resultJSON) }
                        .fold({ NetToolEvent.Done(it) }, { NetToolEvent.Failed(it.message.orEmpty()) })
                }
                trySend(event)
                close()
            }
        }
        val run = Ichorgo.startNodeNetTool(
            stored.yaml,
            stored.activeContext,
            node,
            tool.wire,
            target.trim(),
            TalosJson.encodeToString(NetToolOptions.serializer(), options),
            listener,
        )
        awaitClose { run.cancel() }
    }.buffer(Channel.UNLIMITED)

    fun etcdSnapshot(node: String, destPath: String, encryption: SnapshotEncryption): Flow<SnapshotEvent> = callbackFlow {
        val stored = configs.forCall()
        val listener = object : SnapshotListener {
            override fun onProgress(bytes: Long) {
                trySend(SnapshotEvent.Progress(bytes))
            }

            override fun onDone(path: String, size: Long, sha256: String, errMessage: String) {
                trySend(if (errMessage.isEmpty()) SnapshotEvent.Done(path, size, sha256) else SnapshotEvent.Failed(errMessage))
                close()
            }
        }
        val (yaml, context) = stored.yaml to stored.activeContext
        val run = when (encryption) {
            SnapshotEncryption.None -> Ichorgo.startEtcdSnapshot(yaml, context, node, destPath, listener)
            is SnapshotEncryption.Keys -> Ichorgo.startEtcdSnapshotEncrypted(yaml, context, node, destPath, encryption.recipients, "", listener)
            is SnapshotEncryption.Passphrase -> Ichorgo.startEtcdSnapshotEncrypted(yaml, context, node, destPath, "", encryption.passphrase, listener)
        }
        awaitClose { run.cancel() }
    }.buffer(Channel.CONFLATED) // progress may be dropped, the final event is always kept

    /**
     * StartEtcdNospaceFix: snapshot into [destPath] (none when empty) through [snapshotNode],
     * defragment every member, disarm the alarm, read etcd again. Closing the flow cancels it.
     */
    fun etcdNospaceFix(snapshotNode: String, destPath: String, encryption: SnapshotEncryption): Flow<EtcdFixEvent> = callbackFlow {
        val stored = configs.forCall()
        val listener = object : EtcdFixListener {
            override fun onProgress(json: String) {
                runCatching { TalosJson.decodeFromString(EtcdFixProgress.serializer(), json) }.getOrNull()
                    ?.let { trySend(EtcdFixEvent.Progress(it)) }
            }

            override fun onDone(errMessage: String) {
                trySend(EtcdFixEvent.Done(errMessage.ifEmpty { null }?.let(::goErrorText)))
                close()
            }
        }
        val (recipients, passphrase) = when (encryption) {
            SnapshotEncryption.None -> "" to ""
            is SnapshotEncryption.Keys -> encryption.recipients to ""
            is SnapshotEncryption.Passphrase -> "" to encryption.passphrase
        }
        val run = Ichorgo.startEtcdNospaceFix(stored.yaml, stored.activeContext, snapshotNode, destPath, recipients, passphrase, listener)
        awaitClose { run.cancel() }
    }.buffer(Channel.UNLIMITED) // every step is kept: the timeline needs them

    /**
     * StartImagePull: pull [image] into [namespace] on [nodes] (every node when empty), three
     * at a time. Closing the flow cancels the pulls in flight.
     */
    fun imagePull(nodes: List<String>, image: String, namespace: ImagePullNamespace): Flow<ImagePullEvent> = callbackFlow {
        val stored = configs.forCall()
        val listener = object : ImagePullListener {
            override fun onProgress(json: String) {
                runCatching { TalosJson.decodeFromString(ImagePullProgress.serializer(), json) }.getOrNull()
                    ?.let { trySend(ImagePullEvent.Progress(it)) }
            }

            override fun onDone(errMessage: String) {
                trySend(ImagePullEvent.Done(errMessage.ifEmpty { null }?.let(::goErrorText)))
                close()
            }
        }
        val run = Ichorgo.startImagePull(stored.yaml, stored.activeContext, nodes.joinToString(","), image, namespace.wire, listener)
        awaitClose { run.cancel() }
    }.buffer(Channel.CONFLATED) // each event carries every node's state: the latest is enough

    /**
     * StartEtcdRecover: upload the snapshot at [path] to [node] and bootstrap etcd from it,
     * decrypting with [identity] or [passphrase] on the fly. Closing the flow cancels it
     * (once the bootstrap is requested it cannot be undone).
     */
    fun etcdRecover(node: String, path: String, identity: String, passphrase: String, skipHashCheck: Boolean): Flow<EtcdRecoverEvent> = callbackFlow {
        val stored = configs.forCall()
        val listener = object : EtcdRecoverListener {
            override fun onProgress(json: String) {
                runCatching { TalosJson.decodeFromString(EtcdRecoverProgress.serializer(), json) }.getOrNull()
                    ?.let { trySend(EtcdRecoverEvent.Progress(it)) }
            }

            override fun onDone(errMessage: String) {
                trySend(EtcdRecoverEvent.Done(errMessage.ifEmpty { null }?.let(::goErrorText)))
                close()
            }
        }
        val run = Ichorgo.startEtcdRecover(stored.yaml, stored.activeContext, node, path, identity, passphrase, skipHashCheck, listener)
        awaitClose { run.cancel() }
    }.buffer(Channel.UNLIMITED) // every step is kept: the timeline needs them

    /**
     * StartNodeJoin: [template]'s config, made the new node's, sent to the node in maintenance
     * mode at [address]; then the node followed until it joins. [stop] emitting stops the run,
     * which still reports its end (closing the flow stops it too, without that report). Once the
     * config is sent, only the following stops: an install cannot be undone.
     */
    fun joinNode(
        address: String,
        template: String,
        role: String,
        hostname: String,
        installDisk: String,
        staticAddress: String,
        replacing: Boolean,
        stop: Flow<Any>,
    ): Flow<JoinEvent> = callbackFlow {
        val stored = configs.forCall()
        val listener = object : JoinListener {
            override fun onProgress(json: String) {
                runCatching { TalosJson.decodeFromString(JoinProgress.serializer(), json) }.getOrNull()
                    ?.let { trySend(JoinEvent.Progress(it)) }
            }

            override fun onDone(nodeAddress: String, errMessage: String) {
                trySend(JoinEvent.Done(nodeAddress, errMessage.ifEmpty { null }?.let(::goErrorText)))
                close()
            }
        }
        val run = Ichorgo.startNodeJoin(stored.yaml, stored.activeContext, address, template, role, hostname, installDisk, staticAddress, "", replacing, listener)
        launch {
            stop.first()
            run.cancel()
        }
        awaitClose { run.cancel() }
    }.buffer(Channel.UNLIMITED) // every step is kept: the timeline needs them

    /**
     * StartNewCluster: the draft [draftId] sent to the machine in maintenance mode at [address],
     * then followed until it is bootstrapped. [talosconfig] is the draft's, already stored. [stop]
     * emitting stops the run, which still reports its end; once the config is sent, only the
     * following stops.
     */
    fun newCluster(draftId: String, address: String, talosconfig: String, stop: Flow<Any>): Flow<JoinEvent> = callbackFlow {
        val listener = object : JoinListener {
            override fun onProgress(json: String) {
                runCatching { TalosJson.decodeFromString(JoinProgress.serializer(), json) }.getOrNull()
                    ?.let { trySend(JoinEvent.Progress(it)) }
            }

            override fun onDone(nodeAddress: String, errMessage: String) {
                trySend(JoinEvent.Done(nodeAddress, errMessage.ifEmpty { null }?.let(::goErrorText)))
                close()
            }
        }
        val run = Ichorgo.startNewCluster(draftId, address, talosconfig, listener)
        launch {
            stop.first()
            run.cancel()
        }
        awaitClose { run.cancel() }
    }.buffer(Channel.UNLIMITED) // every step is kept: the timeline needs them

    /**
     * Creates a Hetzner server with the new node's user data and follows it (StartHetznerCreate).
     * Cancelling deletes the server it created, so a collector that goes away does not cancel:
     * only [stop] does, and the run always ends by itself.
     */
    fun hetznerCreate(tokenJson: String, specJson: String, stop: Flow<Any>): Flow<JoinEvent> =
        hetznerRun(stop) { yaml, context, listener -> Ichorgo.startHetznerCreate(yaml, context, tokenJson, specJson, listener) }

    /** Creates an OVHcloud instance and follows it (StartOVHCreate). As for [hetznerCreate], only [stop] cancels. */
    fun ovhCreate(credentialJson: String, specJson: String, stop: Flow<Any>): Flow<JoinEvent> =
        hetznerRun(stop) { yaml, context, listener -> Ichorgo.startOVHCreate(yaml, context, credentialJson, specJson, listener) }

    /**
     * Makes a Talos snapshot with a throwaway OVHcloud instance in rescue mode (StartOVHImage). Done's
     * address is the result JSON. As for [hetznerCreate], only [stop] cancels: it deletes the helper
     * instance and an unfinished snapshot.
     */
    fun ovhImage(credentialJson: String, specJson: String, stop: Flow<Any>): Flow<JoinEvent> =
        hetznerRun(stop) { yaml, context, listener -> Ichorgo.startOVHImage(yaml, context, credentialJson, specJson, listener) }

    /** Creates a Scaleway Instance and follows it (StartScalewayCreate). As for [hetznerCreate], only [stop] cancels. */
    fun scalewayCreate(credentialJson: String, specJson: String, stop: Flow<Any>): Flow<JoinEvent> =
        hetznerRun(stop) { yaml, context, listener -> Ichorgo.startScalewayCreate(yaml, context, credentialJson, specJson, listener) }

    /**
     * Makes a Talos image with a throwaway Scaleway Instance (StartScalewayImage). Done's address is
     * the result JSON. As for [hetznerCreate], only [stop] cancels: it deletes the helper with its
     * volumes and IP, and an unfinished snapshot or image.
     */
    fun scalewayImage(credentialJson: String, specJson: String, stop: Flow<Any>): Flow<JoinEvent> =
        hetznerRun(stop) { yaml, context, listener -> Ichorgo.startScalewayImage(yaml, context, credentialJson, specJson, listener) }

    /** Creates an AWS EC2 instance and follows it (StartAWSCreate). As for [hetznerCreate], only [stop] cancels: it terminates the instance. */
    fun awsCreate(credentialJson: String, specJson: String, stop: Flow<Any>): Flow<JoinEvent> =
        hetznerRun(stop) { yaml, context, listener -> Ichorgo.startAWSCreate(yaml, context, credentialJson, specJson, listener) }

    /** Creates a Compute Engine VM and follows it (StartGCPCreate). As for [hetznerCreate], only [stop] cancels: it deletes the instance. */
    fun gcpCreate(credentialJson: String, specJson: String, stop: Flow<Any>): Flow<JoinEvent> =
        hetznerRun(stop) { yaml, context, listener -> Ichorgo.startGCPCreate(yaml, context, credentialJson, specJson, listener) }

    /**
     * Makes a Talos image with a throwaway Compute Engine VM (StartGCPImage). Done's address is the
     * result JSON. As for [hetznerCreate], only [stop] cancels: it deletes the helper, its data disk
     * and an unfinished image.
     */
    fun gcpImage(credentialJson: String, specJson: String, stop: Flow<Any>): Flow<JoinEvent> =
        hetznerRun(stop) { yaml, context, listener -> Ichorgo.startGCPImage(yaml, context, credentialJson, specJson, listener) }

    /**
     * Makes a Talos AMI with a throwaway instance (StartAWSImage). Done's address is the result
     * JSON. As for [hetznerCreate], only [stop] cancels: it terminates the helper and deletes an
     * unfinished snapshot or AMI.
     */
    fun awsImage(credentialJson: String, specJson: String, stop: Flow<Any>): Flow<JoinEvent> =
        hetznerRun(stop) { yaml, context, listener -> Ichorgo.startAWSImage(yaml, context, credentialJson, specJson, listener) }

    /** Creates an Azure VM and follows it (StartAzureCreate). As for [hetznerCreate], only [stop] cancels: it deletes the VM. */
    fun azureCreate(credentialJson: String, specJson: String, stop: Flow<Any>): Flow<JoinEvent> =
        hetznerRun(stop) { yaml, context, listener -> Ichorgo.startAzureCreate(yaml, context, credentialJson, specJson, listener) }

    /**
     * Makes a Talos managed image with a throwaway Azure VM (StartAzureImage). Done's address is
     * the result JSON. As for [hetznerCreate], only [stop] cancels: it deletes the helper, its data
     * disk and an unfinished image.
     */
    fun azureImage(credentialJson: String, specJson: String, stop: Flow<Any>): Flow<JoinEvent> =
        hetznerRun(stop) { yaml, context, listener -> Ichorgo.startAzureImage(yaml, context, credentialJson, specJson, listener) }

    /**
     * Makes a Talos snapshot with a throwaway server (StartHetznerSnapshot). Done's address is the
     * result JSON. As for [hetznerCreate], only [stop] cancels: it deletes what the run created.
     */
    fun hetznerSnapshot(tokenJson: String, specJson: String, stop: Flow<Any>): Flow<JoinEvent> =
        hetznerRun(stop) { yaml, context, listener -> Ichorgo.startHetznerSnapshot(yaml, context, tokenJson, specJson, listener) }

    /** Puts a machine of Omni in the cluster and follows it (StartOmniAllocate). [stop] only stops following. */
    fun omniAllocate(machineId: String, machineSetId: String, stop: Flow<Any>): Flow<JoinEvent> =
        hetznerRun(stop) { yaml, context, listener -> Ichorgo.startOmniAllocate(yaml, context, machineId, machineSetId, listener) }

    /**
     * Makes a one-node cluster at Hetzner (StartHetznerNewCluster). The first cluster may have no
     * config before it: the run then goes without one. As for [hetznerCreate], only [stop] cancels.
     */
    fun hetznerNewCluster(tokenJson: String, specJson: String, stop: Flow<Any>): Flow<JoinEvent> =
        hetznerRun(stop, needsConfig = false) { yaml, context, listener ->
            Ichorgo.startHetznerNewCluster(yaml, context, tokenJson, specJson, listener)
        }

    private fun hetznerRun(stop: Flow<Any>, needsConfig: Boolean = true, start: (String, String, JoinListener) -> JoinRun): Flow<JoinEvent> = callbackFlow {
        val stored = if (needsConfig) configs.forCall() else configs.config.value
        val listener = object : JoinListener {
            override fun onProgress(json: String) {
                runCatching { TalosJson.decodeFromString(JoinProgress.serializer(), json) }.getOrNull()
                    ?.let { trySend(JoinEvent.Progress(it)) }
            }

            override fun onDone(nodeAddress: String, errMessage: String) {
                trySend(JoinEvent.Done(nodeAddress, errMessage.ifEmpty { null }?.let(::goErrorText)))
                close()
            }
        }
        val run = start(stored?.yaml.orEmpty(), stored?.activeContext.orEmpty(), listener)
        launch {
            stop.first()
            run.cancel()
        }
        awaitClose { }
    }.buffer(Channel.UNLIMITED)

    fun health(): Flow<HealthEvent> = callbackFlow {
        val stored = configs.forCall()
        val run = Ichorgo.startClusterHealth(
            stored.yaml,
            stored.activeContext,
            object : HealthListener {
                override fun onProgress(node: String, message: String) {
                    trySend(HealthEvent.Progress(node, message))
                }

                override fun onDone(errMessage: String) {
                    trySend(HealthEvent.Done(errMessage.ifEmpty { null }?.let(::goErrorText)))
                    close()
                }
            },
        )
        awaitClose { run.cancel() }
    }.buffer(Channel.UNLIMITED) // never drop progress lines or the final Done event
}
