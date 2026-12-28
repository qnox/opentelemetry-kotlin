/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class NoopTest {
    @Test
    fun `the no-op telemetry runs span blocks and no attribute blocks`() {
        val meter = Telemetry.Noop.meter("library")
        val counter = meter.longCounter("a")
        counter.add(1)
        counter.add(1) { error("must not run") }
        counter
            .bind {
                set("k", 1)
                set("k", 0.5)
                set("k", "v")
                set("k", true)
            }.add(1)
        val histogram = meter.doubleHistogram("b")
        histogram.record(1.0)
        histogram.bind { }.record(1.0)
        meter.observableLongGauge("c") { error("must not run") }.close()
        assertFalse(counter.isEnabled)

        val log = Telemetry.Noop.logger("library")
        log.error("a", IllegalStateException())
        log.error("b") { error("must not run") }
        assertFalse(log.isEnabled(Severity.Fatal))

        val tracer = Telemetry.Noop.tracer("library")
        val result =
            tracer.withSpan("root", null) { span ->
                span.set("a", 1)
                span.set("b", "v")
                span.set("c", 0.5)
                span.set("d", true)
                span.setStatus(StatusCode.Ok)
                span.recordException(IllegalStateException())
                span.event("plain")
                span.event("detailed") { error("must not run") }
                span.inject { _, _ -> error("must not run") }
                assertFalse(span.isRecording)
                span.writeTraceparent(ByteArray(55))
            }
        assertEquals(0, result)
        tracer.withSpan("remote", { null }) { }
    }
}
