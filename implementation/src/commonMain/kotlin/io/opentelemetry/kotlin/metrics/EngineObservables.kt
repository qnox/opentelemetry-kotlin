/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.metrics

import io.opentelemetry.kotlin.ReentrantReadWriteLock
import io.opentelemetry.kotlin.attributes.AttributesModel
import io.opentelemetry.kotlin.attributes.fill
import me.qnox.opentelemetry.kotlin.AttributeScope
import me.qnox.opentelemetry.kotlin.Registration
import me.qnox.opentelemetry.kotlin.spi.InstrumentKind
import me.qnox.opentelemetry.kotlin.spi.MetricEngine

/**
 * Connects the observable instruments of one meter to the engine. The engine asks one instrument after the other for its
 * values, but a callback can report to several. So all callbacks run when a collection starts, and their values wait
 * here until the engine asks for them.
 */
internal class EngineObservables(
    private val engine: MetricEngine,
    val callbackRegistry: CallbackRegistry,
) {
    private val lock = ReentrantReadWriteLock()
    private val connected = mutableMapOf<SdkObservableInstrument, ConnectedObservable>()
    private var collections: Registration? = null

    operator fun contains(instrument: SdkObservableInstrument): Boolean = lock.read { instrument in connected }

    fun add(instrument: SdkObservableInstrument, kind: InstrumentKind, isDouble: Boolean) {
        val observable = ConnectedObservable(engine, instrument, kind, isDouble)
        lock.write {
            connected[instrument] = observable
            if (collections == null) {
                collections = engine.onCollect(::collect)
            }
        }
    }

    fun remove(instrument: SdkObservableInstrument) {
        callbackRegistry.unregisterAll(instrument)
        lock.write { connected.remove(instrument) }?.registration?.close()
    }

    private fun collect(now: Long) {
        val writers = lock.read { connected.toMap() }
        writers.values.forEach { it.values.clear() }
        callbackRegistry.collect(writers, now)
    }
}

/** Keeps what callbacks report until the engine encodes it. Only the thread that collects uses [values]. */
private class ConnectedObservable(
    engine: MetricEngine,
    instrument: SdkObservableInstrument,
    kind: InstrumentKind,
    isDouble: Boolean,
) : ObservableStorageWriter {
    val values = mutableListOf<Observation>()

    val registration = engine.observable(
        kind = kind,
        name = instrument.name,
        unit = instrument.unit.orEmpty(),
        description = instrument.description.orEmpty(),
        long = when {
            isDouble -> null
            else -> { -> values.forEach { observe(it.long, it.fill) } }
        },
        double = when {
            isDouble -> { -> values.forEach { observe(it.double, it.fill) } }
            else -> null
        },
    )

    override fun recordLong(value: Long, attributes: AttributesModel, timestampEpochNanos: Long) {
        values += Observation(long = value, attributes = attributes)
    }

    override fun recordDouble(value: Double, attributes: AttributesModel, timestampEpochNanos: Long) {
        values += Observation(double = value, attributes = attributes)
    }
}

private class Observation(
    val long: Long = 0,
    val double: Double = 0.0,
    attributes: AttributesModel,
) {
    val fill: AttributeScope.() -> Unit = { fill(attributes) }
}
