/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin

import me.qnox.opentelemetry.kotlin.internal.NoopScope
import me.qnox.opentelemetry.kotlin.internal.NoopSpanEngine
import me.qnox.opentelemetry.kotlin.spi.NoopTelemetryEngines
import me.qnox.opentelemetry.kotlin.spi.RemoteSpanRecord
import me.qnox.opentelemetry.kotlin.spi.ScopeDescription
import me.qnox.opentelemetry.kotlin.spi.SpanRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpanRecordTest {
    @Test
    fun `a remote span carries its identity and takes no data`() {
        val remote = RemoteSpanRecord(1, 2, 3, SpanRecord.SAMPLED, "a=b")
        remote.status(SpanRecord.ERROR, "ignored")
        assertEquals(listOf<Any?>(1L, 2L, 3L, "a=b"), listOf(remote.traceHigh, remote.traceLow, remote.id, remote.traceStateHeader))
        assertTrue(remote.sampled && remote.isRemote)
        assertFalse(remote.active)
        assertNull(remote.statusMessage)
    }

    @Test
    fun `the no-op takes structured values and links`() {
        val span = Telemetry.Noop.tracer("a").startSpan("b", null)
        NoopSpanEngine.setStructured(span, "key", listOf(1L))
        NoopSpanEngine.link(span, span, null)
        NoopScope.setStructured("key", null)
        assertNull(span.data)
        assertEquals(0, span.dataSize)
    }

    @Test
    fun `the no-op engines are disabled`() {
        val scope = ScopeDescription("library", "1", "https://schema") { set("a", 1) }
        assertFalse(NoopTelemetryEngines.spans(scope).isEnabled)
        assertFalse(NoopTelemetryEngines.logs(scope).isEnabled(9))
        assertFalse(NoopTelemetryEngines.metrics(scope).isEnabled(0))
        assertEquals(listOf(scope.name, scope.version, scope.schemaUrl), listOf("library", "1", "https://schema"))
        assertNull(NoopScope.view)
    }

    @Test
    fun `only an error has a description and ok is final`() {
        val span = Tracer(RecordingSpanEngine(mutableListOf())).startSpan("a", null)
        span.setStatus(StatusCode.Error, "broken")
        assertEquals(StatusCode.Error to "broken", span.statusCode to span.statusDescription)
        span.setStatus(StatusCode.Ok, "ignored")
        span.setStatus(StatusCode.Error, "late")
        assertEquals(StatusCode.Ok to "", span.statusCode to span.statusDescription)
    }
}
