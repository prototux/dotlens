package net.prototux.dotlens.ui

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import net.prototux.dotlens.ui.graph.DownloadEvent
import net.prototux.dotlens.ui.graph.EvenRelease
import net.prototux.dotlens.ui.graph.EvenServersApproval
import net.prototux.dotlens.ui.graph.FirmwareBackend
import net.prototux.dotlens.ui.graph.FirmwarePackage
import net.prototux.dotlens.ui.graph.FirmwareTarget
import net.prototux.dotlens.ui.graph.FlashEvent
import net.prototux.dotlens.ui.graph.FlashStep
import net.prototux.dotlens.ui.graph.Loaded
import net.prototux.dotlens.ui.graph.Outcome
import net.prototux.dotlens.ui.graph.PackageSource
import net.prototux.dotlens.ui.graph.RealFlashConsent
import net.prototux.dotlens.ui.graph.SafetyCheck

fun firmwarePackage(
    id: String,
    target: FirmwareTarget = FirmwareTarget.Glasses,
    version: String? = "2.1.0",
    problems: List<String> = emptyList(),
    warnings: List<String> = emptyList(),
) = FirmwarePackage(id, target, "$id.bin", version, 1_500_000, "ab".repeat(32), PackageSource.Imported, problems, warnings)

/** Records every call; set [ringUpdates], [realFlashEnabled], [importUnavailable] and [evenBlocked] before building the model. */
class FakeFirmware : FirmwareBackend {
    override val packages = MutableStateFlow<List<FirmwarePackage>>(emptyList())
    override var ringUpdates = false
    override var realFlashEnabled = false
    override var importUnavailable: String? = null
    var evenBlocked: String? = null

    var imported: Loaded<FirmwarePackage> = Loaded.Failed(Outcome.Failed("cancelled"))
    var releases: Loaded<List<EvenRelease>> = Loaded.Ok(emptyList())
    val checkList = MutableStateFlow<List<SafetyCheck>>(emptyList())
    var rehearsal: List<FlashEvent> = listOf(FlashEvent.Step(FlashStep.Starting), FlashEvent.Sending(10, 10), FlashEvent.Step(FlashStep.Done))
    var download: List<DownloadEvent> = emptyList()

    val evenChecks = mutableListOf<Pair<FirmwareTarget, EvenServersApproval>>()
    val downloads = mutableListOf<EvenRelease>()
    val rehearsed = mutableListOf<String>()
    val flashed = mutableListOf<RealFlashConsent>()

    override suspend fun importPackage(target: FirmwareTarget): Loaded<FirmwarePackage> {
        (imported as? Loaded.Ok)?.let { ok -> packages.update { listOf(ok.value) + it } }
        return imported
    }

    override suspend fun evenUnavailable(): String? = evenBlocked

    override suspend fun forget(id: String): Outcome {
        packages.update { list -> list.filterNot { it.id == id } }
        return Outcome.Ok()
    }

    override suspend fun checkEven(target: FirmwareTarget, approval: EvenServersApproval): Loaded<List<EvenRelease>> {
        evenChecks += target to approval
        return releases
    }

    override fun download(release: EvenRelease, approval: EvenServersApproval): Flow<DownloadEvent> = flow {
        downloads += release
        download.forEach { e ->
            if (e is DownloadEvent.Done) packages.update { listOf(e.pkg) + it }
            emit(e)
        }
    }

    override fun checks(pkg: FirmwarePackage): Flow<List<SafetyCheck>> = checkList

    override fun rehearse(pkg: FirmwarePackage): Flow<FlashEvent> = flow {
        rehearsed += pkg.id
        rehearsal.forEach { emit(it) }
    }

    override fun flash(pkg: FirmwarePackage, consent: RealFlashConsent): Flow<FlashEvent> = flow {
        flashed += consent
        emit(FlashEvent.Step(FlashStep.Done))
    }
}
