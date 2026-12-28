// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin.tracing.sampling

import io.opentelemetry.kotlin.attributes.AttributeContainer
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.tracing.SpanContext
import io.opentelemetry.kotlin.tracing.SpanKind
import io.opentelemetry.kotlin.tracing.model.SpanLink

internal class ParentBasedSampler(
    private val root: Sampler,
    private val remoteParentSampled: Sampler,
    private val remoteParentNotSampled: Sampler,
    private val localParentSampled: Sampler,
    private val localParentNotSampled: Sampler,
) : Sampler {

    /** The root sampler if the others follow the parent, as they do by default. */
    val rootOfDefaultRules: Sampler?
        get() = root.takeIf {
            remoteParentSampled === AlwaysOnSampler &&
                remoteParentNotSampled === AlwaysOffSampler &&
                localParentSampled === AlwaysOnSampler &&
                localParentNotSampled === AlwaysOffSampler
        }

    override val description: String
        get() =
            "ParentBased{" +
                "root:${root.description}," +
                "remoteParentSampled:${remoteParentSampled.description}," +
                "remoteParentNotSampled:${remoteParentNotSampled.description}," +
                "localParentSampled:${localParentSampled.description}," +
                "localParentNotSampled:${localParentNotSampled.description}" +
                "}"

    override fun shouldSample(
        context: Context,
        traceIdBytes: ByteArray,
        name: String,
        spanKind: SpanKind,
        attributes: AttributeContainer,
        links: List<SpanLink>,
    ): SamplingResult {
        val parent = SpanContext.fromContext(context)
        val delegate = when {
            !parent.isValid -> root
            parent.isRemote && parent.traceFlags.isSampled -> remoteParentSampled
            parent.isRemote && !parent.traceFlags.isSampled -> remoteParentNotSampled
            parent.traceFlags.isSampled -> localParentSampled
            else -> localParentNotSampled
        }
        return delegate.shouldSample(context, traceIdBytes, name, spanKind, attributes, links)
    }

    override suspend fun shutdown(): OperationResultCode = shutdownSamplers(
        listOf(root, remoteParentSampled, remoteParentNotSampled, localParentSampled, localParentNotSampled)
    )
}
