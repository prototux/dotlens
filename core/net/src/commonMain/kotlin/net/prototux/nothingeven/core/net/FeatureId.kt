package net.prototux.nothingeven.core.net

import kotlin.jvm.JvmInline

/** The feature on whose behalf a request is made; Even-cloud toggles are per feature (PLAN §2.4). */
@JvmInline
value class FeatureId(val value: String) {
    override fun toString(): String = value
}
