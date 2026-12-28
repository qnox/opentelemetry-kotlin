// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin.metrics

import io.opentelemetry.kotlin.InstrumentationScopeInfo
import io.opentelemetry.kotlin.NoopOpenTelemetry
import io.opentelemetry.kotlin.error.SdkError
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.error.SdkErrorSeverity
import io.opentelemetry.kotlin.error.reportError
import io.opentelemetry.kotlin.resource.Resource
import me.qnox.opentelemetry.kotlin.official.EngineInstruments
import me.qnox.opentelemetry.kotlin.official.EngineMeter
import me.qnox.opentelemetry.kotlin.spi.InstrumentKind
import me.qnox.opentelemetry.kotlin.spi.MetricEngine
import me.qnox.opentelemetry.kotlin.spi.NoopTelemetryEngines
import me.qnox.opentelemetry.kotlin.spi.ScopeDescription

internal class MeterImpl(
    val instrumentationScopeInfo: InstrumentationScopeInfo,
    val resource: Resource,
    private val sdkErrorHandler: SdkErrorHandler,
    private val engine: MetricEngine,
    internal val callbackRegistry: CallbackRegistry = CallbackRegistry(sdkErrorHandler),
) : Meter, EngineMeter {
    private val instruments = EngineInstruments(engine, sdkErrorHandler)
    override val errors: SdkErrorHandler get() = sdkErrorHandler
    private val observables = EngineObservables(engine, callbackRegistry)

    override fun engineFor(instrument: String): MetricEngine = when {
        isValidInstrumentName(instrument) -> engine
        else -> NoopTelemetryEngines.metrics(NOOP_SCOPE)
    }

    override fun createLongGauge(
        name: String,
        unit: String?,
        description: String?,
    ): LongGauge {
        val noopMeter = obtainNoopMeterIfInvalid(name)
        if (noopMeter != null) {
            return noopMeter.createLongGauge(name, unit, description)
        }
        return instruments.createLongGauge(name, unit, description)
    }

    override fun createDoubleGauge(
        name: String,
        unit: String?,
        description: String?,
    ): DoubleGauge {
        val noopMeter = obtainNoopMeterIfInvalid(name)
        if (noopMeter != null) {
            return noopMeter.createDoubleGauge(name, unit, description)
        }
        return instruments.createDoubleGauge(name, unit, description)
    }

    override fun createDoubleUpDownCounter(
        name: String,
        unit: String?,
        description: String?,
    ): DoubleUpDownCounter {
        val noopMeter = obtainNoopMeterIfInvalid(name)
        if (noopMeter != null) {
            return noopMeter.createDoubleUpDownCounter(name, unit, description)
        }
        return instruments.createDoubleUpDownCounter(name, unit, description)
    }

    override fun createLongUpDownCounter(
        name: String,
        unit: String?,
        description: String?,
    ): LongUpDownCounter {
        val noopMeter = obtainNoopMeterIfInvalid(name)
        if (noopMeter != null) {
            return noopMeter.createLongUpDownCounter(name, unit, description)
        }
        return instruments.createLongUpDownCounter(name, unit, description)
    }

    override fun createObservableDoubleCounter(
        name: String,
        unit: String?,
        description: String?,
        vararg callbacks: (ObservableDoubleMeasurement) -> Unit,
    ): ObservableDoubleCounter {
        val noopMeter = obtainNoopMeterIfInvalid(name)
        if (noopMeter != null) {
            return noopMeter.createObservableDoubleCounter(name, unit, description, *callbacks)
        }
        val instrument = ObservableDoubleCounterImpl(name, unit, description, observables)
        observables.add(instrument, InstrumentKind.Counter, isDouble = true)
        for (callback in callbacks) {
            instrument.registerCallback(callback)
        }
        return instrument
    }

    override fun createObservableLongCounter(
        name: String,
        unit: String?,
        description: String?,
        vararg callbacks: (ObservableLongMeasurement) -> Unit,
    ): ObservableLongCounter {
        val noopMeter = obtainNoopMeterIfInvalid(name)
        if (noopMeter != null) {
            return noopMeter.createObservableLongCounter(name, unit, description, *callbacks)
        }
        val instrument = ObservableLongCounterImpl(name, unit, description, observables)
        observables.add(instrument, InstrumentKind.Counter, isDouble = false)
        for (callback in callbacks) {
            instrument.registerCallback(callback)
        }
        return instrument
    }

    override fun createObservableLongUpDownCounter(
        name: String,
        unit: String?,
        description: String?,
        vararg callbacks: (ObservableLongMeasurement) -> Unit,
    ): ObservableLongUpDownCounter {
        val noopMeter = obtainNoopMeterIfInvalid(name)
        if (noopMeter != null) {
            return noopMeter.createObservableLongUpDownCounter(name, unit, description, *callbacks)
        }
        val instrument = ObservableLongUpDownCounterImpl(name, unit, description, observables)
        observables.add(instrument, InstrumentKind.UpDownCounter, isDouble = false)
        for (callback in callbacks) {
            instrument.registerCallback(callback)
        }
        return instrument
    }

    override fun createObservableDoubleUpDownCounter(
        name: String,
        unit: String?,
        description: String?,
        vararg callbacks: (ObservableDoubleMeasurement) -> Unit,
    ): ObservableDoubleUpDownCounter {
        val noopMeter = obtainNoopMeterIfInvalid(name)
        if (noopMeter != null) {
            return noopMeter.createObservableDoubleUpDownCounter(name, unit, description, *callbacks)
        }
        val instrument = ObservableDoubleUpDownCounterImpl(name, unit, description, observables)
        observables.add(instrument, InstrumentKind.UpDownCounter, isDouble = true)
        for (callback in callbacks) {
            instrument.registerCallback(callback)
        }
        return instrument
    }

    override fun createObservableLongGauge(
        name: String,
        unit: String?,
        description: String?,
        vararg callbacks: (ObservableLongMeasurement) -> Unit,
    ): ObservableLongGauge {
        val noopMeter = obtainNoopMeterIfInvalid(name)
        if (noopMeter != null) {
            return noopMeter.createObservableLongGauge(name, unit, description, *callbacks)
        }
        val instrument = ObservableLongGaugeImpl(name, unit, description, observables)
        observables.add(instrument, InstrumentKind.Gauge, isDouble = false)
        for (callback in callbacks) {
            instrument.registerCallback(callback)
        }
        return instrument
    }

    override fun createObservableDoubleGauge(
        name: String,
        unit: String?,
        description: String?,
        vararg callbacks: (ObservableDoubleMeasurement) -> Unit,
    ): ObservableDoubleGauge {
        val noopMeter = obtainNoopMeterIfInvalid(name)
        if (noopMeter != null) {
            return noopMeter.createObservableDoubleGauge(name, unit, description, *callbacks)
        }
        val instrument = ObservableDoubleGaugeImpl(name, unit, description, observables)
        observables.add(instrument, InstrumentKind.Gauge, isDouble = true)
        for (callback in callbacks) {
            instrument.registerCallback(callback)
        }
        return instrument
    }

    override fun batchCallback(
        measurement: ObservableMeasurement,
        vararg additionalMeasurements: ObservableMeasurement,
        callback: () -> Unit,
    ): AutoCloseable {
        val measurements = listOf(measurement, *additionalMeasurements)
        val observed = measurements.mapNotNull { (it as? SdkObservableMeasurement)?.instrument }
            .filterTo(mutableSetOf()) { it in observables }
        if (observed.size < measurements.toSet().size) {
            sdkErrorHandler.reportError(
                SdkError.ApiMisuse(
                    api = "Meter.batchCallback",
                    message = "Ignoring measurements of instruments that are closed, invalid or belong to another meter.",
                    severity = SdkErrorSeverity.WARNING,
                )
            )
        }
        if (observed.isEmpty()) {
            return getNoopMeter().batchCallback(measurement, *additionalMeasurements, callback = callback)
        }
        return callbackRegistry.register(observed, callback)
    }

    /**
     * Returns a noop meter if [name] is not a valid
     * [instrument name](https://opentelemetry.io/docs/specs/otel/metrics/api/#instrument-name-syntax),
     * so callers fall back to a noop instrument rather than destabilizing the host or risking a
     * name collision from rewriting. Returns `null` when [name] is valid.
     */
    private fun obtainNoopMeterIfInvalid(name: String): Meter? = if (isValidInstrumentName(name)) {
        null
    } else {
        getNoopMeter()
    }

    private fun getNoopMeter(): Meter = NoopOpenTelemetry.meterProvider.getMeter("")

    /**
     * Checks [name] against the
     * [instrument name syntax](https://opentelemetry.io/docs/specs/otel/metrics/api/#instrument-name-syntax):
     * a non-empty ASCII string starting with a letter, followed by up to
     * [MAX_INSTRUMENT_NAME_CHARS] - 1 alphanumeric characters, `_`, `.`, `-`, or `/`.
     */
    private fun isValidInstrumentName(name: String): Boolean {
        if (INSTRUMENT_NAME.matches(name)) {
            return true
        }
        sdkErrorHandler.reportError(
            SdkError.ApiMisuse(
                api = "Instrument.name",
                message = "Instrument name is invalid; returning a noop instrument. " +
                    "Names must be 1-$MAX_INSTRUMENT_NAME_CHARS ASCII characters, start with a letter, " +
                    "and contain only alphanumeric characters, '_', '.', '-', and '/'.",
                severity = SdkErrorSeverity.WARNING,
            )
        )
        return false
    }

    private companion object {
        val NOOP_SCOPE = ScopeDescription("noop")

        /**
         * The maximum length instrument names must support, per
         * https://opentelemetry.io/docs/specs/otel/metrics/api/#instrument-name-syntax.
         */
        const val MAX_INSTRUMENT_NAME_CHARS = 255

        val INSTRUMENT_NAME = Regex("^[A-Za-z][A-Za-z0-9_./-]{0,254}$")
    }
}
