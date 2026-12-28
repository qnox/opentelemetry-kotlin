/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.coroutines

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import me.qnox.opentelemetry.kotlin.Telemetry
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class RunTest {
    private class TestSdk(
        private val onExport: suspend () -> Unit = {},
        private val onFlush: suspend () -> Unit = {},
    ) : TelemetrySdk,
        Telemetry by Telemetry.Noop {
        override var nextExportIn: Duration = 30.milliseconds

        override suspend fun export() = onExport()

        var onPressure: () -> Unit = {}

        override fun onBufferPressure(listener: () -> Unit) {
            onPressure = listener
        }

        override suspend fun flush() = true.also { onFlush() }

        override suspend fun shutdown() = flush()
    }

    @Test
    fun `it exports when due or a buffer fills up and flushes at its cancellation`() =
        runTest {
            val events = mutableListOf<String>()
            val sdk = TestSdk({ events += "export at $currentTime" }, { events += "flush at $currentTime" })
            val job = launch { sdk.run() }
            testScheduler.advanceTimeBy(65)
            sdk.nextExportIn = 60.seconds
            testScheduler.advanceTimeBy(100)
            sdk.onPressure()
            testScheduler.advanceTimeBy(100)
            job.cancelAndJoin()
            assertEquals(listOf("export at 30", "export at 60", "export at 90", "export at 165", "flush at 265"), events)
        }

    @Test
    fun `a flush that hangs does not hold up the cancellation`() =
        runTest {
            val sdk = TestSdk(onFlush = { awaitCancellation() })
            val job = launch { sdk.run(flushTimeout = 2.seconds) }
            testScheduler.advanceTimeBy(10)
            job.cancelAndJoin()
            assertEquals(2_010, currentTime)
        }

    @Test
    fun `a cancellation does not abort a running export`() =
        runTest {
            val events = mutableListOf<String>()
            val sdk =
                TestSdk(
                    onExport = {
                        delay(500)
                        events += "exported at $currentTime"
                    },
                    onFlush = { events += "flush at $currentTime" },
                )
            val job = launch { sdk.run() }
            testScheduler.advanceTimeBy(100)
            job.cancelAndJoin()
            assertEquals(listOf("exported at 530", "flush at 530"), events)
        }

    @Test
    fun `an export that hangs is aborted after the timeout`() =
        runTest {
            var isAborted = false
            val sdk =
                TestSdk(onExport = {
                    try {
                        awaitCancellation()
                    } finally {
                        isAborted = true
                    }
                })
            val job = launch { sdk.run(flushTimeout = 2.seconds) }
            testScheduler.advanceTimeBy(100)
            job.cancelAndJoin()
            testScheduler.runCurrent()
            assertEquals(2_100, currentTime)
            assertTrue(isAborted)
        }

    @Test
    fun `an export that breaks ends the loop`() =
        runTest {
            val sdk = TestSdk(onExport = { error("broken") })
            assertFailsWith<IllegalStateException> { sdk.run() }
        }
}
