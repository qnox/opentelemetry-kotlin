// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin.metrics

import io.opentelemetry.kotlin.ReentrantReadWriteLock

internal abstract class BaseObservableLongInstrument(
    override val name: String,
    override val unit: String?,
    override val description: String?,
    private val observables: EngineObservables,
) : AsynchronousInstrument<ObservableLongMeasurement>, SdkObservableInstrument {

    private val lifecycleLock = ReentrantReadWriteLock()
    private var closed: Boolean = false
    override val measurement: SdkObservableLongMeasurement = SdkObservableLongMeasurement(this)

    override fun registerCallback(callback: (ObservableLongMeasurement) -> Unit): AutoCloseable {
        return lifecycleLock.write {
            if (closed) {
                AutoCloseable { }
            } else {
                observables.callbackRegistry.register(setOf(this)) {
                    callback(measurement)
                }
            }
        }
    }

    override fun activate(writer: ObservableStorageWriter?, timestampEpochNanos: Long) {
        measurement.activate(writer, timestampEpochNanos)
    }

    override fun deactivate() {
        measurement.deactivate()
    }

    override fun close() {
        lifecycleLock.write {
            if (!closed) {
                closed = true
                observables.remove(this)
            }
        }
    }
}

internal abstract class BaseObservableDoubleInstrument(
    override val name: String,
    override val unit: String?,
    override val description: String?,
    private val observables: EngineObservables,
) : AsynchronousInstrument<ObservableDoubleMeasurement>, SdkObservableInstrument {

    private val lifecycleLock = ReentrantReadWriteLock()
    private var closed: Boolean = false
    override val measurement: SdkObservableDoubleMeasurement = SdkObservableDoubleMeasurement(this)

    override fun registerCallback(callback: (ObservableDoubleMeasurement) -> Unit): AutoCloseable {
        return lifecycleLock.write {
            if (closed) {
                AutoCloseable { }
            } else {
                observables.callbackRegistry.register(setOf(this)) {
                    callback(measurement)
                }
            }
        }
    }

    override fun activate(writer: ObservableStorageWriter?, timestampEpochNanos: Long) {
        measurement.activate(writer, timestampEpochNanos)
    }

    override fun deactivate() {
        measurement.deactivate()
    }

    override fun close() {
        lifecycleLock.write {
            if (!closed) {
                closed = true
                observables.remove(this)
            }
        }
    }
}

internal class ObservableLongCounterImpl(
    name: String,
    unit: String?,
    description: String?,
    observables: EngineObservables,
) : BaseObservableLongInstrument(name, unit, description, observables), ObservableLongCounter

internal class ObservableDoubleCounterImpl(
    name: String,
    unit: String?,
    description: String?,
    observables: EngineObservables,
) : BaseObservableDoubleInstrument(name, unit, description, observables), ObservableDoubleCounter

internal class ObservableLongUpDownCounterImpl(
    name: String,
    unit: String?,
    description: String?,
    observables: EngineObservables,
) : BaseObservableLongInstrument(name, unit, description, observables), ObservableLongUpDownCounter

internal class ObservableDoubleUpDownCounterImpl(
    name: String,
    unit: String?,
    description: String?,
    observables: EngineObservables,
) : BaseObservableDoubleInstrument(name, unit, description, observables), ObservableDoubleUpDownCounter

internal class ObservableLongGaugeImpl(
    name: String,
    unit: String?,
    description: String?,
    observables: EngineObservables,
) : BaseObservableLongInstrument(name, unit, description, observables), ObservableLongGauge

internal class ObservableDoubleGaugeImpl(
    name: String,
    unit: String?,
    description: String?,
    observables: EngineObservables,
) : BaseObservableDoubleInstrument(name, unit, description, observables), ObservableDoubleGauge
