package app.lumio

import app.airvault.core.islands.PairedSignature
import app.airvault.core.islands.Verdict
import app.lumio.data.MonotonicClock
import app.lumio.data.config.Limits
import app.lumio.data.config.ProviderConfig
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.Broadcast
import app.lumio.data.provider.Http
import app.lumio.data.provider.Kind
import app.lumio.data.provider.OpKey
import app.lumio.data.provider.Provider
import app.lumio.data.provider.Request
import app.lumio.data.provider.Trait
import app.lumio.data.sched.Scheduler
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient

/**
 * A signature with the island's acceptance for facts that are all true, for a test that broadcasts bytes it did not sign. The code under
 * test does not read the facts again.
 */
internal fun <T> acceptedSignature(value: T): PairedSignature<T> {
    val verdict = PairedSignature.decide(answersThisRequest = true, signatureVerifies = true, signerIsPairedAccount = true) { value }
    return (verdict as Verdict.Accepted<PairedSignature<T>>).acceptance
}

/**
 * A provider that takes a broadcast on every network and records each one, with its network and bytes, before it answers with [answer]. A test
 * reads [sent] to see whether a broadcast was made and on which network.
 */
internal class BroadcastRecorder(private val answer: (Broadcast) -> String) : Provider {
    val sent = CopyOnWriteArrayList<Broadcast>()
    override val id = "broadcast-recorder"
    override val kind = Kind.RPC
    override val traits: Set<Trait> = setOf(Trait.KEYLESS)

    override fun supports(net: NetworkId, op: OpKey, cfg: ProviderConfig): Boolean = op == OpKey.on(net, "broadcast")

    override fun defaultLimits(cfg: ProviderConfig): Limits = Limits(rps = 1_000.0, burst = 1_000, maxConcurrent = 8)

    override suspend fun <T> execute(req: Request<T>, cfg: ProviderConfig, http: Http): T {
        val broadcast = req as Broadcast
        sent += broadcast
        @Suppress("UNCHECKED_CAST")
        return answer(broadcast) as T
    }

    /** A scheduler whose only provider is this recorder. */
    fun scheduler(scope: CoroutineScope): Scheduler = Scheduler(
        providers = listOf(this),
        configs = { emptyMap() },
        http = Http(OkHttpClient()),
        clock = MonotonicClock,
        random = Random(3),
        scope = scope,
    )
}
