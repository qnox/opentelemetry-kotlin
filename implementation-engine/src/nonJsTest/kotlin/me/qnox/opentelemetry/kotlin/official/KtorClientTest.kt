/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import io.ktor.client.request.get
import io.opentelemetry.kotlin.OpenTelemetry
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.context.installContextStorage
import io.opentelemetry.kotlin.context.runWithContext
import io.opentelemetry.kotlin.context.uninstallContextStorage
import io.opentelemetry.kotlin.instrumentation.ktor.client.openTelemetryKtorClientPlugin
import io.opentelemetry.kotlin.tracing.Span
import io.opentelemetry.kotlin.tracing.SpanCreationAction
import io.opentelemetry.kotlin.tracing.SpanKind
import io.opentelemetry.kotlin.tracing.Tracer
import io.opentelemetry.kotlin.tracing.TracerProvider
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The official instrumentation of the Ktor client, which knows nothing of this library. It looks for the parent of
 * its span in the implicit context of the thread, so it finds the right one only where no coroutines take turns.
 */
class KtorClientTest {
    private val otel = WatchedOpenTelemetry(TelemetrySdk { }.asOpenTelemetry())
    private val tracer = otel.tracerProvider.getTracer("test")
    private val client = HttpClient(MockEngine { respondOk() }) { install(openTelemetryKtorClientPlugin(otel)) }

    private val requests get() = otel.started.filter { it.first == "GET" }.map { it.second }

    @BeforeTest
    fun install() = assertTrue(installContextStorage(ThreadContextStorage))

    @AfterTest
    fun uninstall() {
        setCurrentThreadContext(null)
        assertTrue(uninstallContextStorage(ThreadContextStorage))
    }

    @Test
    fun `blocking code gives a request its parent`() {
        val parent = tracer.startSpan("parent")
        Span.storeInContext(Context.current(), parent).runWithContext { runBlocking { client.get("http://localhost") } }
        assertEquals(parent.spanContext.spanId, requests.single().parent.spanId)
        assertFalse(requests.single().isRecording())
    }

    @Test
    fun `coroutines that take turns give a request the wrong parent`() {
        val parents = List(2) { tracer.startSpan("parent $it") }
        runBlocking {
            coroutineScope {
                for (parent in parents) {
                    launch {
                        val scope = Span.storeInContext(Context.current(), parent).attach()
                        yield()
                        client.get("http://localhost")
                        scope.detach()
                    }
                }
            }
        }
        assertEquals(2, requests.size)
        assertNotEquals(parents.map { it.spanContext.spanId }.toSet(), requests.map { it.parent.spanId }.toSet())
    }

    @Test
    fun `a request does not see the span of its coroutine`() {
        runBlocking {
            tracer.withSpan("parent") { client.get("http://localhost") }
        }
        assertFalse(requests.single().parent.isValid)
    }
}

/** Remembers the spans that start. */
private class WatchedOpenTelemetry(
    private val otel: OpenTelemetry,
) : OpenTelemetry by otel,
    TracerProvider {
    val started = mutableListOf<Pair<String, Span>>()
    override val tracerProvider: TracerProvider get() = this

    override fun getTracer(
        name: String,
        version: String?,
        schemaUrl: String?,
        attributes: (AttributesMutator.() -> Unit)?,
    ): Tracer = WatchedTracer(otel.tracerProvider.getTracer(name, version, schemaUrl, attributes))

    private inner class WatchedTracer(
        private val tracer: Tracer,
    ) : Tracer by tracer {
        override fun startSpan(
            name: String,
            parentContext: Context?,
            spanKind: SpanKind,
            startTimestamp: Long,
            spanType: String?,
            action: (SpanCreationAction.() -> Unit)?,
        ): Span = tracer.startSpan(name, parentContext, spanKind, startTimestamp, spanType, action).also { started += name to it }
    }
}
