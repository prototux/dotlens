package net.prototux.nothingeven.platform.desktop.secret

import java.io.IOException

/** A Secret Service call failed (no service, D-Bus error, a prompt dismissed or timed out). */
class SecretServiceException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** What `SearchItems` found; object paths. */
internal data class Found(val unlocked: List<String>, val locked: List<String>)

/**
 * The few freedesktop Secret Service calls the store needs (Secret Service API 0.2), with object paths as
 * strings so the store logic is testable without a bus. Every call blocks and throws [SecretServiceException].
 */
internal interface SecretServiceBus : AutoCloseable {
    fun search(attributes: Map<String, String>): Found

    /** Unlocks [objects], showing the keyring's own prompt if it needs one; returns the ones now unlocked. */
    fun unlock(objects: List<String>): List<String>

    fun secret(item: String): ByteArray

    /** Creates or replaces (same attributes) an item in the default collection, unlocking it first. */
    fun store(label: String, attributes: Map<String, String>, secret: ByteArray)

    fun delete(item: String)
}
