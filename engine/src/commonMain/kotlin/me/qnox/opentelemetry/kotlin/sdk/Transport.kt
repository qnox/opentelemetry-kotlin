/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

/** A POST request and its response. It is only valid during the call that receives it. */
public class HttpExchange internal constructor(
    /** Alternates names and values. */
    public val headers: Array<String>,
) {
    public var url: String = ""
        internal set

    /** The first [length] bytes are the content of the request. */
    public var body: ByteArray = ByteArray(0)
        internal set
    public var length: Int = 0
        internal set

    /** To be set to the HTTP status of the response. A negative number means that none arrived. */
    public var status: Int = NO_RESPONSE

    /** To be set to the seconds in the `Retry-After` header of the response, if it has one. */
    public var retryAfterSeconds: Int = 0

    internal companion object {
        const val NO_RESPONSE = -1
    }
}

/**
 * The only thing this library needs from an HTTP client. It must give up after a while when the server does not
 * answer, because the next export waits for it.
 */
public fun interface Transport {
    /** Sends the request in [exchange] and stores the response there. */
    public suspend fun post(exchange: HttpExchange)
}
