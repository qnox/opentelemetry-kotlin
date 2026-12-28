/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

/** The encoded spans or log records of one scope, until a batch takes them. */
internal class RecordCollector(
    private val scope: Scope,
    private val resource: ByteArray,
    budget: ByteBudget,
) {
    val queue = RecordQueue(budget)
    private val records = ProtobufWriter()

    /** Appends records of about [limit] bytes to the request in [writer] and returns their number. */
    fun collect(
        writer: ProtobufWriter,
        limit: Int,
        atLeastOne: Boolean,
    ): Int {
        records.clear()
        val count = queue.drainTo(records, limit, atLeastOne)
        if (count > 0) writer.request(resource, scope, records)
        return count
    }
}

/** Fills the batches of one signal from all scopes. One thread at a time may use it. */
internal class RecordSource(
    private val scopes: () -> List<RecordCollector>,
) {
    /** The scope that comes first in the next batch, so that a busy one does not keep the others out. */
    private var first = 0

    /** Whether the last [fill] left records behind because of its limit. */
    var hasMore = false
        private set

    /** Appends a request of at most about [limit] bytes to [writer] and returns its number of records. */
    fun fill(
        writer: ProtobufWriter,
        limit: Int = Int.MAX_VALUE,
    ): Int {
        val scopes = scopes()
        var count = 0
        hasMore = false
        for (i in scopes.indices) {
            val scope = scopes[(first + i) % scopes.size]
            count += scope.collect(writer, limit - writer.size, atLeastOne = count == 0)
            if (scope.queue.hasMore) {
                hasMore = true
                first = (first + i + 1) % scopes.size
                break
            }
        }
        return count
    }
}
