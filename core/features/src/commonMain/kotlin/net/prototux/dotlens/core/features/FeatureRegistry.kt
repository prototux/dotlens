package net.prototux.nothingeven.core.features

import net.prototux.nothingeven.core.features.dashboard.DashboardFeature
import net.prototux.nothingeven.core.features.input.InputFeature
import net.prototux.nothingeven.core.features.menu.MenuFeature
import net.prototux.nothingeven.core.features.notifications.NotificationsFeature
import net.prototux.nothingeven.core.features.settings.SettingsFeature

/** The compile-time list of features (PLAN §2: no plug-in loading for native apps). */
class FeatureRegistry(val features: List<Feature>) {
    init {
        val ids = features.map { it.id }
        require(ids.toSet().size == ids.size) { "duplicate feature ids: $ids" }
        features.forEach { f ->
            require(f.settings.fields.any { it.key == Feature.ENABLED }) { "${f.id} has no '${Feature.ENABLED}' setting" }
        }
    }

    inline fun <reified F : Feature> get(): F? = features.filterIsInstance<F>().firstOrNull()

    companion object {
        /** P2 daily-driver apps and P3 input. Each instance keeps its UI state, so the app graph builds this once. */
        fun builtIn(): FeatureRegistry = FeatureRegistry(
            listOf(SettingsFeature(), InputFeature(), MenuFeature(), NotificationsFeature(), DashboardFeature()),
        )
    }
}
