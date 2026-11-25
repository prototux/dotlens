package net.prototux.nothingeven.ui.apps

import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.AppsSettings

/** Edits the apps' part of the settings. */
internal fun SettingsEditor.editApps(name: String, change: (AppsSettings) -> AppsSettings) =
    edit(name) { it.copy(apps = change(it.apps)) }

/** Reports [problem] as a failed [action]; true when there was one (the caller then stops). */
internal fun ActionTracker.refused(action: String, problem: String?): Boolean {
    if (problem != null) report(action, Outcome.Failed(problem))
    return problem != null
}
