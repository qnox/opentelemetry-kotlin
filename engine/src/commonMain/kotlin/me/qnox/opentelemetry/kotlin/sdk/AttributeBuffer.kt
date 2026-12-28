/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import me.qnox.opentelemetry.kotlin.spi.AttributeSink

/**
 * A reusable list of attributes that the caller fills and the engine then looks up or encodes.
 * Primitive values are stored without boxing. A key set twice keeps its last value.
 */
internal class AttributeBuffer(
    /** The thread this buffer is scratch space of, or null for a copy. */
    val owner: ThreadState? = null,
) : AttributeSink() {
    var size: Int = 0
        private set
    private var keys = arrayOfNulls<String>(INITIAL_CAPACITY)
    private var kinds = ByteArray(INITIAL_CAPACITY)

    /** A [String], or the bytes of an encoded structure. */
    private var objects = arrayOfNulls<Any>(INITIAL_CAPACITY)
    private var bits = LongArray(INITIAL_CAPACITY)

    /** Does not depend on the order of the attributes, because an attribute set has none. */
    var hash: Int = 0
        private set

    /** Attributes that did not fit since [clear]. */
    override var dropped: Int = 0
    private var maxSize = Int.MAX_VALUE
    private var maxValueLength = Int.MAX_VALUE

    fun clear() {
        size = 0
        hash = 0
        dropped = 0
        limit(Int.MAX_VALUE, Int.MAX_VALUE)
    }

    /** Takes at most [size] attributes from now on, and cuts strings longer than [valueLength]. */
    fun limit(
        size: Int,
        valueLength: Int,
    ) {
        maxSize = size
        maxValueLength = valueLength
    }

    override fun set(
        key: String,
        value: String,
    ) = add(key, AttributeKind.STRING, value.cutTo(maxValueLength), 0)

    override fun set(
        key: String,
        value: Long,
    ) = add(key, AttributeKind.LONG, null, value)

    override fun set(
        key: String,
        value: Double,
    ) = add(key, AttributeKind.DOUBLE, null, value.toBits())

    override fun set(
        key: String,
        value: Boolean,
    ) = add(key, AttributeKind.BOOLEAN, null, if (value) 1 else 0)

    override val isEmpty: Boolean get() = size == 0

    override fun contains(key: String): Boolean = indexOf(key) >= 0

    override fun setStructured(
        key: String,
        value: Any?,
    ) {
        val writer = ProtobufWriter()
        writer.anyValue(value, maxValueLength)
        add(key, AttributeKind.STRUCTURE, writer.toByteArray(), 0)
    }

    private fun add(
        key: String,
        kind: Byte,
        content: Any?,
        valueBits: Long,
    ) {
        if (key.isEmpty()) return
        val index = size
        val existing = indexOf(key)
        if (existing >= 0) {
            hash -= entryHash(keys[existing]!!, kinds[existing], objects[existing], bits[existing])
            put(existing, key, kind, content, valueBits)
        } else if (index >= maxSize) {
            dropped++
            return
        } else {
            if (index == keys.size) grow()
            put(index, key, kind, content, valueBits)
            size = index + 1
        }
        hash += entryHash(key, kind, content, valueBits)
    }

    private fun put(
        index: Int,
        key: String,
        kind: Byte,
        content: Any?,
        valueBits: Long,
    ) {
        keys[index] = key
        kinds[index] = kind
        objects[index] = content
        bits[index] = valueBits
    }

    private fun indexOf(key: String): Int {
        val keys = keys
        for (i in 0 until size) if (same(keys[i], key)) return i
        return -1
    }

    private fun entryHash(
        key: String,
        kind: Byte,
        content: Any?,
        valueBits: Long,
    ): Int {
        val valueHash =
            when (content) {
                null -> (valueBits xor (valueBits ushr 32)).toInt()
                is ByteArray -> content.contentHashCode()
                else -> content.hashCode()
            }
        val mixed = (key.hashCode() * KEY_FACTOR + valueHash) * VALUE_FACTOR + kind
        return mixed xor (mixed ushr 15)
    }

    private fun grow() {
        val capacity = size * 2
        keys = keys.copyOf(capacity)
        kinds = kinds.copyOf(capacity)
        objects = objects.copyOf(capacity)
        bits = bits.copyOf(capacity)
    }

    fun key(index: Int): String = keys[index]!!

    fun kind(index: Int): Byte = kinds[index]

    /** The value of a string attribute. */
    fun string(index: Int): String = objects[index] as String

    /** The encoded content of a structured value. */
    fun structure(index: Int): ByteArray = objects[index] as ByteArray

    /** The value of a long attribute, the bits of a double one, or 1 for `true`. */
    fun bits(index: Int): Long = bits[index]

    fun copy(): AttributeBuffer =
        AttributeBuffer().also {
            it.size = size
            it.hash = hash
            it.keys = keys.copyOf(size)
            it.kinds = kinds.copyOf(size)
            it.objects = objects.copyOf(size)
            it.bits = bits.copyOf(size)
        }

    /** Whether both hold the same attribute set, in any order. */
    fun sameAttributes(other: AttributeBuffer): Boolean {
        if (hash != other.hash || size != other.size) return false
        for (i in 0 until size) {
            // Callers nearly always set the attributes in the same order.
            val j = if (same(keys[i], other.keys[i])) i else other.indexOf(keys[i]!!)
            if (j < 0 || !sameValue(i, other, j)) return false
        }
        return true
    }

    private fun sameValue(
        index: Int,
        other: AttributeBuffer,
        otherIndex: Int,
    ): Boolean =
        bits[index] == other.bits[otherIndex] &&
            kinds[index] == other.kinds[otherIndex] &&
            sameContent(objects[index], other.objects[otherIndex])

    /** Equal literals are nearly always one object, and comparing references first saves a call on Native. */
    private fun same(
        one: String?,
        other: String?,
    ): Boolean = one === other || one == other

    private fun sameContent(
        one: Any?,
        other: Any?,
    ): Boolean = one === other || if (one is ByteArray) other is ByteArray && one.contentEquals(other) else one == other

    private companion object {
        const val INITIAL_CAPACITY = 8
        const val KEY_FACTOR = 31
        const val VALUE_FACTOR = -1640531527
    }
}

internal object AttributeKind {
    const val STRING: Byte = 1
    const val BOOLEAN: Byte = 2
    const val LONG: Byte = 3
    const val DOUBLE: Byte = 4
    const val STRUCTURE: Byte = 5
}

/** The first [length] characters, where a surrogate pair counts as one. */
internal fun String.cutTo(length: Int): String {
    if (this.length <= length) return this
    var end = 0
    repeat(length) {
        if (end >= this.length) return this
        val isPair = this[end].isHighSurrogate() && end + 1 < this.length && this[end + 1].isLowSurrogate()
        end += if (isPair) 2 else 1
    }
    return if (end >= this.length) this else substring(0, end)
}
