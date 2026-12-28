/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.testing

/** Reads a metrics, traces or logs request, which are alike down to the [record]. */
internal fun <T> ProtobufReader.request(record: ProtobufReader.(Origin) -> T): List<T> =
    buildList {
        forEachField {
            var resource = emptyMap<String, Any?>()
            message().forEachField { field ->
                when (field) {
                    1 -> resource = message().attributes(1)
                    2 -> addAll(message().scope(resource, record))
                    else -> skip()
                }
            }
        }
    }

private fun <T> ProtobufReader.scope(
    resource: Map<String, Any?>,
    record: ProtobufReader.(Origin) -> T,
): List<T> =
    buildList {
        var origin = Origin(resource, "")
        forEachField { field ->
            when (field) {
                1 -> origin = Origin(resource, message().name())
                2 -> add(message().record(origin))
                else -> skip()
            }
        }
    }

private fun ProtobufReader.name(): String {
    var name = ""
    forEachField { if (it == 1) name = string() else skip() }
    return name
}

/** The attributes in the fields [number] of a message that has nothing else of interest. */
private fun ProtobufReader.attributes(number: Int): Map<String, Any?> =
    buildMap {
        forEachField { if (it == number) put(message()) else skip() }
    }

internal fun MutableMap<String, Any?>.put(entry: ProtobufReader) {
    var key = ""
    var value: Any? = null
    entry.forEachField { field ->
        when (field) {
            1 -> key = entry.string()
            2 -> value = entry.message().value()
            else -> entry.skip()
        }
    }
    put(key, value)
}

internal fun ProtobufReader.value(): Any? {
    var value: Any? = null
    forEachField { field ->
        when (field) {
            1 -> value = string()
            2 -> value = varint() != 0L
            3 -> value = varint()
            4 -> value = double()
            5 -> value = message().run { buildList { forEachField { add(message().value()) } } }
            6 -> value = message().attributes(1)
            7 -> value = bytes()
            else -> skip()
        }
    }
    return value
}
