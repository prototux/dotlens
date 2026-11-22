package net.prototux.nothingeven.ui.providers

/** One collapsible row of the Providers screen: a kind with its status; [form] is null for a kind not built yet. */
data class ProviderRowUi(
    val kind: String,
    val label: String,
    val usedBy: String?,
    val status: ProviderStatus,
    val form: ProviderFormUi?,
    val expanded: Boolean,
)

data class ProviderGroupUi(val title: String, val rows: List<ProviderRowUi>)

/** [ui]'s kinds as the screen lists them: in [ProviderCatalog.GROUPS] order, unknown kinds last, empty groups left out. */
fun providerGroups(ui: ProvidersUi): List<ProviderGroupUi> {
    val rows = ui.forms.map { row(it.kind, it.status, it, ui.expanded) } +
        ui.missing.map { row(it, ProviderStatus(ProviderHealth.NotConfigured, NOT_IN_THIS_VERSION), null, ui.expanded) }
    val byGroup = rows.groupBy { ProviderCatalog.group(it.kind) }
    val titles = ProviderCatalog.GROUPS.map { it.title } + ProviderCatalog.OTHER
    return titles.mapNotNull { title ->
        val members = byGroup[title] ?: return@mapNotNull null
        val order = ProviderCatalog.GROUPS.firstOrNull { it.title == title }?.kinds.orEmpty()
        // Listed kinds in the catalog's order; the rest keep the registry's.
        ProviderGroupUi(title, members.sortedBy { r -> order.indexOf(r.kind).let { if (it < 0) Int.MAX_VALUE else it } })
    }
}

private fun row(kind: String, status: ProviderStatus, form: ProviderFormUi?, expanded: String?) =
    ProviderRowUi(kind, form?.label ?: ProviderLabels.kind(kind), ProviderCatalog.usedBy(kind), status, form, kind == expanded)
