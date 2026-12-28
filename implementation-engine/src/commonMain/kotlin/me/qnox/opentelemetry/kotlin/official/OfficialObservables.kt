/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.metrics.ObservableDoubleCounter
import io.opentelemetry.kotlin.metrics.ObservableDoubleGauge
import io.opentelemetry.kotlin.metrics.ObservableDoubleMeasurement
import io.opentelemetry.kotlin.metrics.ObservableDoubleUpDownCounter
import io.opentelemetry.kotlin.metrics.ObservableLongCounter
import io.opentelemetry.kotlin.metrics.ObservableLongGauge
import io.opentelemetry.kotlin.metrics.ObservableLongMeasurement
import io.opentelemetry.kotlin.metrics.ObservableLongUpDownCounter
import io.opentelemetry.kotlin.metrics.ObservableMeasurement
import me.qnox.opentelemetry.kotlin.DoubleObserver
import me.qnox.opentelemetry.kotlin.LongObserver
import me.qnox.opentelemetry.kotlin.spi.AttributeSink
import me.qnox.opentelemetry.kotlin.spi.InstrumentKind
import me.qnox.opentelemetry.kotlin.spi.MetricEngine
import kotlin.concurrent.atomics.AtomicReference

/** Changes seldom, and is read without a lock. */
internal class Registrations<T> {
    private val entries = AtomicReference(emptyList<T>())

    val all: List<T> get() = entries.load()

    fun add(entry: T): AutoCloseable {
        change { it + entry }
        return AutoCloseable { change { it - entry } }
    }

    fun clear() = entries.store(emptyList())

    private inline fun change(edit: (List<T>) -> List<T>) {
        while (true) {
            val before = entries.load()
            if (entries.compareAndSet(before, edit(before))) return
        }
    }
}

/**
 * Where the callbacks of one instrument report to. An engine collects one instrument after the other, always on
 * one thread at a time, and only during its turn does a measurement pass values on.
 */
internal abstract class Measurement : ObservableMeasurement {
    val batches = Registrations<Batch>()

    /** Set while a [Batch] runs, which reports to several instruments at once. */
    var waiting: MutableList<() -> Unit>? = null
}

internal class LongMeasurement :
    Measurement(),
    ObservableLongMeasurement {
    var observer: LongObserver? = null

    override fun record(
        value: Long,
        attributes: (AttributesMutator.() -> Unit)?,
    ) {
        val waiting = waiting
        if (waiting == null) {
            val observer = observer ?: return
            if (attributes == null) {
                observer.observe(value)
            } else {
                observer.observe(value) {
                    (this as AttributeSink).fill(attributes)
                }
            }
        } else {
            val recorded = attributes?.let(::RecordedAttributes)
            waiting +=
                {
                    if (recorded == null) {
                        observer?.observe(value)
                    } else {
                        observer?.observe(value) {
                            recorded.replay(this as AttributeSink)
                        }
                    }
                }
        }
    }
}

internal class DoubleMeasurement :
    Measurement(),
    ObservableDoubleMeasurement {
    var observer: DoubleObserver? = null

    override fun record(
        value: Double,
        attributes: (AttributesMutator.() -> Unit)?,
    ) {
        val waiting = waiting
        if (waiting == null) {
            val observer = observer ?: return
            if (attributes == null) {
                observer.observe(value)
            } else {
                observer.observe(value) {
                    (this as AttributeSink).fill(attributes)
                }
            }
        } else {
            val recorded = attributes?.let(::RecordedAttributes)
            waiting +=
                {
                    if (recorded == null) {
                        observer?.observe(value)
                    } else {
                        observer?.observe(value) {
                            recorded.replay(this as AttributeSink)
                        }
                    }
                }
        }
    }
}

/** Keeps attributes until the turn of their instrument. */
private class RecordedAttributes(
    attributes: AttributesMutator.() -> Unit,
) : StructuredAttributes {
    private val calls = mutableListOf<AttributeSink.() -> Unit>()

    init {
        callUser("attributes") { attributes() }
    }

    fun replay(sink: AttributeSink) = calls.forEach { sink.it() }

    override fun setStringAttribute(
        key: String,
        value: String,
    ) {
        calls += { set(key, value) }
    }

    override fun setLongAttribute(
        key: String,
        value: Long,
    ) {
        calls += { set(key, value) }
    }

    override fun setDoubleAttribute(
        key: String,
        value: Double,
    ) {
        calls += { set(key, value) }
    }

    override fun setBooleanAttribute(
        key: String,
        value: Boolean,
    ) {
        calls += { set(key, value) }
    }

    override fun setStructured(
        key: String,
        value: Any?,
    ) {
        calls += { setStructured(key, value) }
    }
}

/** One callback for several instruments. It runs once per collection, at the turn of the first of them. */
internal class Batch(
    private val measurements: List<Measurement>,
    private val callback: () -> Unit,
) {
    private val undelivered = HashMap<Measurement, List<() -> Unit>>()

    fun deliver(measurement: Measurement) {
        if (measurement !in undelivered) run()
        undelivered.remove(measurement)?.forEach { it() }
    }

    private fun run() {
        for (measurement in measurements) {
            val values = mutableListOf<() -> Unit>()
            undelivered[measurement] = values
            measurement.waiting = values
        }
        callUser("a batch of instruments", callback)
        for (measurement in measurements) measurement.waiting = null
    }
}

internal fun registerBatch(
    measurements: List<Measurement>,
    callback: () -> Unit,
): AutoCloseable {
    val batch = Batch(measurements, callback)
    val registrations = measurements.map { it.batches.add(batch) }
    return AutoCloseable { registrations.forEach { it.close() } }
}

/** The callbacks of one instrument. */
private class Callbacks<M : Measurement>(
    val measurement: M,
    initial: Array<out (M) -> Unit>,
) {
    val registered = Registrations<(M) -> Unit>()

    init {
        initial.forEach(registered::add)
    }

    fun run() {
        for (callback in registered.all) callUser("an observable instrument") { callback(measurement) }
        for (batch in measurement.batches.all) batch.deliver(measurement)
    }

    fun clear() {
        registered.clear()
        measurement.batches.clear()
    }
}

/** The three kinds differ only in the engine. */
internal class OfficialObservableLong(
    engine: MetricEngine,
    kind: InstrumentKind,
    override val name: String,
    override val unit: String?,
    override val description: String?,
    callbacks: Array<out (ObservableLongMeasurement) -> Unit>,
) : ObservableLongCounter,
    ObservableLongUpDownCounter,
    ObservableLongGauge {
    private val callbacks = Callbacks(LongMeasurement(), callbacks)
    override val measurement: ObservableLongMeasurement get() = callbacks.measurement

    private val registration =
        engine.observable(kind, name, unit.orEmpty(), description.orEmpty(), long = ::collect, double = null)

    private fun collect(observer: LongObserver) {
        callbacks.measurement.observer = observer
        callbacks.run()
        callbacks.measurement.observer = null
    }

    override fun registerCallback(callback: (ObservableLongMeasurement) -> Unit): AutoCloseable = callbacks.registered.add(callback)

    override fun close() {
        registration.close()
        callbacks.clear()
    }
}

/** Like [OfficialObservableLong]. */
internal class OfficialObservableDouble(
    engine: MetricEngine,
    kind: InstrumentKind,
    override val name: String,
    override val unit: String?,
    override val description: String?,
    callbacks: Array<out (ObservableDoubleMeasurement) -> Unit>,
) : ObservableDoubleCounter,
    ObservableDoubleUpDownCounter,
    ObservableDoubleGauge {
    private val callbacks = Callbacks(DoubleMeasurement(), callbacks)
    override val measurement: ObservableDoubleMeasurement get() = callbacks.measurement

    private val registration =
        engine.observable(kind, name, unit.orEmpty(), description.orEmpty(), long = null, double = ::collect)

    private fun collect(observer: DoubleObserver) {
        callbacks.measurement.observer = observer
        callbacks.run()
        callbacks.measurement.observer = null
    }

    override fun registerCallback(callback: (ObservableDoubleMeasurement) -> Unit): AutoCloseable = callbacks.registered.add(callback)

    override fun close() {
        registration.close()
        callbacks.clear()
    }
}
