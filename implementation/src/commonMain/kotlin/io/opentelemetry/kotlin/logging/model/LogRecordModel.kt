// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin.logging.model

import io.opentelemetry.kotlin.InstrumentationScopeInfo
import io.opentelemetry.kotlin.ReentrantReadWriteLock
import io.opentelemetry.kotlin.ReportOnce
import io.opentelemetry.kotlin.attributes.AnyValue
import io.opentelemetry.kotlin.attributes.AttributesModel
import io.opentelemetry.kotlin.attributes.DEFAULT_ATTRIBUTE_LIMIT
import io.opentelemetry.kotlin.attributes.DEFAULT_ATTRIBUTE_VALUE_LENGTH_LIMIT
import io.opentelemetry.kotlin.attributes.reportLimitDrop
import io.opentelemetry.kotlin.behavior.AttributeLimitsBehavior
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.error.guard
import io.opentelemetry.kotlin.error.guardOrDefault
import io.opentelemetry.kotlin.error.sdkGuard
import io.opentelemetry.kotlin.error.userCode
import io.opentelemetry.kotlin.logging.LogRecordDataImpl
import io.opentelemetry.kotlin.logging.SeverityNumber
import io.opentelemetry.kotlin.logging.data.LogRecordData
import io.opentelemetry.kotlin.logging.normalizeLogBody
import io.opentelemetry.kotlin.resource.Resource
import io.opentelemetry.kotlin.tracing.SpanContext
import kotlin.concurrent.Volatile

/**
 * A log record for a processor that the program wrote, which gets this object itself. It has a lock only once it has
 * attributes. The other properties do not depend on each other.
 */
internal class LogRecordModel(
    override val resource: Resource,
    override val instrumentationScopeInfo: InstrumentationScopeInfo,
    timestamp: Long?,
    observedTimestamp: Long,
    body: Any?,
    eventName: String?,
    severityText: String?,
    severityNumber: SeverityNumber?,
    spanContext: SpanContext,
    private val logRecordLimits: AttributeLimitsBehavior,
    private val sdkErrorHandler: SdkErrorHandler,
) : ReadWriteLogRecord {

    @Volatile private var time: Long = timestamp ?: UNSET

    @Volatile private var observedTime: Long = observedTimestamp

    @Volatile private var content: Any? = sdkErrorHandler.guardOrDefault(null, BODY_ERROR) {
        normalizeLogBody(body)
    }

    @Volatile override var severityNumber: SeverityNumber? = severityNumber

    @Volatile override var severityText: String? = severityText

    @Volatile override var spanContext: SpanContext = spanContext

    @Volatile override var eventName: String? = eventName

    /** Null until the first attribute. */
    @Volatile private var attrs: LockedAttributes? = null

    override var timestamp: Long?
        get() = time.takeUnless { it == UNSET }
        set(value) {
            time = value ?: UNSET
        }

    override var observedTimestamp: Long?
        get() = observedTime.takeUnless { it == UNSET }
        set(value) {
            observedTime = value ?: UNSET
        }

    override var body: Any?
        get() = content
        set(value) = sdkErrorHandler.guard(BODY_ERROR) {
            content = normalizeLogBody(value)
        }

    override val attributes: Map<String, Any>
        get() = attrs?.read { attributes }.orEmpty()

    override val droppedAttributesCount: Int
        get() = attrs?.read { droppedAttributesCount } ?: 0

    /** Before other threads can see this record. Otherwise the first attribute takes a lock that all records share. */
    fun expectAttributes() {
        attrs = LockedAttributes()
    }

    /** Input that the program supplied must never escape a public API method, so a failure is reported and swallowed. */
    private inline fun change(details: String, action: AttributesModel.() -> Unit) {
        sdkErrorHandler.sdkGuard(details) {
            val target = attrs ?: creationLock.write { attrs ?: LockedAttributes().also { attrs = it } }
            target.lock.write { target.model.action() }
        }
    }

    override fun setBooleanAttribute(key: String, value: Boolean) {
        change("LogRecord.setBooleanAttribute failed") {
            setBooleanAttribute(key, value)
        }
    }

    override fun setStringAttribute(key: String, value: String) {
        change("LogRecord.setStringAttribute failed") {
            setStringAttribute(key, value)
        }
    }

    override fun setLongAttribute(key: String, value: Long) {
        change("LogRecord.setLongAttribute failed") {
            setLongAttribute(key, value)
        }
    }

    override fun setDoubleAttribute(key: String, value: Double) {
        change("LogRecord.setDoubleAttribute failed") {
            setDoubleAttribute(key, value)
        }
    }

    override fun setBooleanListAttribute(
        key: String,
        value: List<Boolean>
    ) {
        change("LogRecord.setBooleanListAttribute failed") {
            userCode { setBooleanListAttribute(key, value) }
        }
    }

    override fun setStringListAttribute(
        key: String,
        value: List<String>
    ) {
        change("LogRecord.setStringListAttribute failed") {
            userCode { setStringListAttribute(key, value) }
        }
    }

    override fun setLongListAttribute(
        key: String,
        value: List<Long>
    ) {
        change("LogRecord.setLongListAttribute failed") {
            userCode { setLongListAttribute(key, value) }
        }
    }

    override fun setDoubleListAttribute(
        key: String,
        value: List<Double>
    ) {
        change("LogRecord.setDoubleListAttribute failed") {
            userCode { setDoubleListAttribute(key, value) }
        }
    }

    override fun setByteArrayAttribute(key: String, value: ByteArray) {
        change("LogRecord.setByteArrayAttribute failed") {
            setByteArrayAttribute(key, value)
        }
    }

    override fun setAnyValueAttribute(key: String, value: AnyValue) {
        change("LogRecord.setAnyValueAttribute failed") {
            userCode { setAnyValueAttribute(key, value) }
        }
    }

    override fun removeAttribute(key: String) {
        change("LogRecord.removeAttribute failed") {
            removeAttribute(key)
        }
    }

    override fun toLogRecordData(): LogRecordData {
        var attributes = emptyMap<String, Any>()
        var dropped = 0
        attrs?.read {
            attributes = this.attributes
            dropped = droppedAttributesCount
        }
        return LogRecordDataImpl(
            timestamp = timestamp,
            observedTimestamp = observedTimestamp,
            severityNumber = severityNumber,
            severityText = severityText,
            body = content,
            eventName = eventName,
            spanContext = spanContext,
            attributes = attributes,
            resource = resource,
            instrumentationScopeInfo = instrumentationScopeInfo,
            droppedAttributesCount = dropped,
        )
    }

    private inner class LockedAttributes {
        val lock = ReentrantReadWriteLock()
        private val limitDropReported = ReportOnce()
        val model = AttributesModel(
            attributeLimit = logRecordLimits.attributeCountLimit ?: DEFAULT_ATTRIBUTE_LIMIT,
            attributeValueLengthLimit = logRecordLimits.attributeValueLengthLimit
                ?: DEFAULT_ATTRIBUTE_VALUE_LENGTH_LIMIT,
            onDropped = {
                sdkErrorHandler.reportLimitDrop(limitDropReported, "LogRecord.setAttribute", "log record", "Attribute")
            },
        )

        inline fun <T> read(action: AttributesModel.() -> T): T = lock.read { model.action() }
    }

    private companion object {
        const val UNSET = Long.MIN_VALUE
        const val BODY_ERROR = "LogRecord.body failed"
        val creationLock = ReentrantReadWriteLock()
    }
}
