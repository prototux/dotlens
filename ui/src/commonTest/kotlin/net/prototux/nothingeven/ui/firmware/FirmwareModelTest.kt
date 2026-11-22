package net.prototux.nothingeven.ui.firmware

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.ui.FakeGraph
import net.prototux.nothingeven.ui.firmwarePackage
import net.prototux.nothingeven.ui.graph.CheckState
import net.prototux.nothingeven.ui.graph.DownloadEvent
import net.prototux.nothingeven.ui.graph.EVEN_FIRMWARE_HOSTS
import net.prototux.nothingeven.ui.graph.EvenRelease
import net.prototux.nothingeven.ui.graph.FirmwareTarget
import net.prototux.nothingeven.ui.graph.FlashEvent
import net.prototux.nothingeven.ui.graph.FlashStep
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.SafetyCheck
import net.prototux.nothingeven.ui.settle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FirmwareModelTest {
    private val glasses = FirmwareTarget.Glasses
    private val release = EvenRelease(glasses, "2.2.0", latest = true, sizeBytes = 100)
    private val passed = listOf(SafetyCheck("Battery", CheckState.Passed), SafetyCheck("Same version on both lenses", CheckState.Passed))

    @Test
    fun evenIsContactedOnlyAfterTheWarningIsConfirmedAndTheWarningNamesTheHosts() = runTest {
        val graph = FakeGraph()
        graph.firmware.releases = Loaded.Ok(listOf(release))
        val model = FirmwareModel(graph, backgroundScope)

        model.askEven(glasses)
        settle()
        assertEquals(glasses, model.state.value.confirmEvenFor)
        assertEquals(EVEN_FIRMWARE_HOSTS, model.state.value.evenHosts)
        model.cancelEven()
        settle()
        assertTrue(graph.firmware.evenChecks.isEmpty(), "cancelled: nothing sent")

        model.askEven(glasses)
        model.confirmEven()
        settle()
        assertEquals(listOf(glasses), graph.firmware.evenChecks.map { it.first })
        assertEquals(EVEN_FIRMWARE_HOSTS, graph.firmware.evenChecks.single().second.hosts)
        assertEquals(release, (model.state.value.glasses.even as EvenCheckUi.Listed).latest)
        assertNull(model.state.value.confirmEvenFor)
    }

    @Test
    fun aDownloadNeedsAConfirmedCheckThatListedTheVersionAndSelectsThePackage() = runTest {
        val graph = FakeGraph()
        val pkg = firmwarePackage("dl")
        graph.firmware.download = listOf(DownloadEvent.Progress(50, 100), DownloadEvent.Done(pkg))
        val model = FirmwareModel(graph, backgroundScope)

        model.download(release)
        settle()
        assertTrue(graph.firmware.downloads.isEmpty(), "no check yet")
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)

        graph.firmware.releases = Loaded.Ok(listOf(release))
        model.askEven(glasses)
        model.confirmEven()
        settle()
        model.download(release.copy(version = "9.9.9"))
        settle()
        assertTrue(graph.firmware.downloads.isEmpty(), "a version the check did not list")

        model.download(release)
        settle()
        assertEquals(listOf(release), graph.firmware.downloads)
        assertEquals("dl", model.state.value.glasses.selected?.id)
        assertNull(model.state.value.glasses.download)
    }

    @Test
    fun aFailedCheckDropsTheApprovalSoNothingCanBeDownloaded() = runTest {
        val graph = FakeGraph()
        graph.firmware.releases = Loaded.Failed(Outcome.Failed("sign-in needed"))
        val model = FirmwareModel(graph, backgroundScope)
        model.askEven(glasses)
        model.confirmEven()
        settle()
        assertTrue(model.state.value.glasses.even is EvenCheckUi.Failed)
        model.download(release)
        settle()
        assertTrue(graph.firmware.downloads.isEmpty())
    }

    @Test
    fun theSimulatorRunReportsEachStepAndMarksThePackageRehearsed() = runTest {
        val graph = FakeGraph()
        graph.firmware.packages.value = listOf(firmwarePackage("a"))
        val model = FirmwareModel(graph, backgroundScope)
        settle()

        model.rehearse(glasses)
        settle()
        val t = model.state.value.glasses
        assertEquals(listOf("a"), graph.firmware.rehearsed)
        val run = assertNotNull(t.run)
        assertTrue(run.done && run.onSimulator)
        assertTrue(t.rehearsed)
        assertTrue(graph.firmware.flashed.isEmpty(), "a rehearsal never takes the real path")
    }

    @Test
    fun aSimulatorFailureIsShownAndTheRunIsNotRehearsed() = runTest {
        val graph = FakeGraph()
        graph.firmware.packages.value = listOf(firmwarePackage("a"))
        graph.firmware.rehearsal = listOf(FlashEvent.Step(FlashStep.SendingInfo), FlashEvent.Failed(FlashStep.SendingInfo, "the glasses refused the size"))
        val model = FirmwareModel(graph, backgroundScope)
        settle()
        model.rehearse(glasses)
        settle()
        val t = model.state.value.glasses
        assertEquals("the glasses refused the size", t.run?.failed)
        assertFalse(t.rehearsed)
        assertEquals("Stopped at “sending the update details”: the glasses refused the size", FirmwareText.run(assertNotNull(t.run)))
    }

    @Test
    fun aRunThatEndsWithoutTheLastStepIsNotADone() = runTest {
        val graph = FakeGraph()
        graph.firmware.packages.value = listOf(firmwarePackage("a"))
        graph.firmware.rehearsal = listOf(FlashEvent.Step(FlashStep.Starting))
        val model = FirmwareModel(graph, backgroundScope)
        settle()
        model.rehearse(glasses)
        settle()
        assertEquals("Stopped before the end", model.state.value.glasses.run?.failed)
        assertFalse(model.state.value.glasses.rehearsed)
    }

    @Test
    fun aPackageWithProblemsIsNeverRunNotEvenOnTheSimulator() = runTest {
        val graph = FakeGraph()
        graph.firmware.packages.value = listOf(firmwarePackage("bad", problems = listOf("Not a G2 package")))
        val model = FirmwareModel(graph, backgroundScope)
        settle()
        assertFalse(model.state.value.glasses.canRehearse)
        model.rehearse(glasses)
        settle()
        assertTrue(graph.firmware.rehearsed.isEmpty())
        assertEquals(Outcome.Failed("Not a G2 package"), model.state.value.actions.last?.outcome)
    }

    @Test
    fun realHardwareIsRefusedWhileTheFlagIsOffWhateverElsePasses() = runTest {
        val graph = FakeGraph()
        graph.firmware.packages.value = listOf(firmwarePackage("a"))
        graph.firmware.checkList.value = passed
        val model = FirmwareModel(graph, backgroundScope) { "1234" }
        settle()
        model.rehearse(glasses)
        settle()
        model.prepareRealFlash(glasses)
        model.typeConfirmation(glasses, "update glasses to 2.1.0 1234")
        model.flashReal(glasses)
        settle()
        assertTrue(graph.firmware.flashed.isEmpty())
        assertNull(model.state.value.glasses.phrase, "no phrase is even offered")
        assertEquals(Outcome.Failed(FirmwareModel.REAL_OFF), model.state.value.actions.last?.outcome)
        assertFalse(model.state.value.realFlashEnabled)
    }

    @Test
    fun withTheFlagOnRealHardwareStillNeedsTheRehearsalTheChecksAndTheTypedPhraseEachRun() = runTest {
        val graph = FakeGraph()
        graph.firmware.realFlashEnabled = true
        graph.firmware.packages.value = listOf(firmwarePackage("a"))
        graph.firmware.checkList.value = listOf(SafetyCheck("Model and serial", CheckState.Unknown))
        val codes = ArrayDeque(listOf("1111", "2222"))
        val model = FirmwareModel(graph, backgroundScope) { codes.removeFirst() }
        settle()

        model.prepareRealFlash(glasses)
        settle()
        assertEquals("Run this package on the simulator first", (model.state.value.actions.last?.outcome as Outcome.Failed).detail)

        model.rehearse(glasses)
        settle()
        model.prepareRealFlash(glasses)
        settle()
        assertEquals("Every safety check must pass first", (model.state.value.actions.last?.outcome as Outcome.Failed).detail)

        graph.firmware.checkList.value = passed
        settle()
        model.prepareRealFlash(glasses)
        settle()
        assertEquals("update glasses to 2.1.0 1111", model.state.value.glasses.phrase)

        model.typeConfirmation(glasses, "update glasses to 2.1.0")
        model.flashReal(glasses)
        settle()
        assertTrue(graph.firmware.flashed.isEmpty(), "a wrong phrase")

        model.typeConfirmation(glasses, "update glasses to 2.1.0 1111")
        model.flashReal(glasses)
        settle()
        assertEquals(listOf("a"), graph.firmware.flashed.map { it.packageId })
        assertNull(model.state.value.glasses.phrase, "used up by the run")

        model.typeConfirmation(glasses, "update glasses to 2.1.0 1111")
        model.flashReal(glasses)
        settle()
        assertEquals(1, graph.firmware.flashed.size, "the same phrase does not run again")
    }

    @Test
    fun withoutTheTokenAndKeyEvenIsNotOfferedAndTheWarningDoesNotOpen() = runTest {
        val graph = FakeGraph()
        val why = "Not checked: add your Even login token under Even account (firmware) in Providers. Nothing was sent to Even."
        graph.firmware.evenBlocked = why
        val model = FirmwareModel(graph, backgroundScope)
        settle()
        assertEquals(why, model.state.value.evenUnavailable, "the screen disables the button and shows why")

        model.askEven(glasses)
        model.confirmEven()
        settle()
        assertNull(model.state.value.confirmEvenFor)
        assertTrue(graph.firmware.evenChecks.isEmpty(), "nothing asked")
        assertEquals(Outcome.Failed(why), model.state.value.actions.last?.outcome)
    }

    @Test
    fun aPlatformWithoutAFilePickerSaysSoInsteadOfOfferingImport() = runTest {
        val graph = FakeGraph()
        graph.firmware.importUnavailable = "Importing a file is not available on this device yet"
        val model = FirmwareModel(graph, backgroundScope)
        settle()
        assertEquals("Importing a file is not available on this device yet", model.state.value.importUnavailable)
        assertEquals("No package yet. Check Even's servers.", FirmwareText.noPackage(canImport = false, canCheckEven = true))
        val neither = FirmwareText.noPackage(false, false)
        assertTrue("Even account (firmware)" in neither && "Providers" in neither, neither)
        assertTrue("extract_signing.sh" in FirmwareText.EVEN_HOW_TO, "the help says how to get the key")
    }

    @Test
    fun theEvenCheckIsOfferedOnceTheAccountIsAddedInProviders() = runTest {
        val graph = FakeGraph()
        graph.firmware.evenBlocked = "Not checked: add your Even login token under Even account (firmware) in Providers. Nothing was sent to Even."
        val model = FirmwareModel(graph, backgroundScope)
        settle()
        assertNotNull(model.state.value.evenUnavailable)

        // The user adds both on the Providers screen and comes back.
        graph.firmware.evenBlocked = null
        model.refreshEven()
        settle()
        assertNull(model.state.value.evenUnavailable)
        model.askEven(glasses)
        settle()
        assertEquals(glasses, model.state.value.confirmEvenFor, "the D35 warning still comes first")
        assertTrue(graph.firmware.evenChecks.isEmpty(), "nothing asked before the warning is accepted")
    }

    @Test
    fun aPackageWithAWarningRunsOnTheSimulatorButNeverOnRealHardware() = runTest {
        val graph = FakeGraph()
        graph.firmware.realFlashEnabled = true
        val warning = "Not checked against Even's hash (Even gave no hash for the file); only its size was"
        graph.firmware.packages.value = listOf(firmwarePackage("a", warnings = listOf(warning)))
        graph.firmware.checkList.value = passed
        val model = FirmwareModel(graph, backgroundScope)
        settle()

        model.rehearse(glasses)
        settle()
        assertEquals(listOf("a"), graph.firmware.rehearsed)
        assertTrue(model.state.value.glasses.rehearsed)

        model.prepareRealFlash(glasses)
        settle()
        assertNull(model.state.value.glasses.phrase, "no phrase for an unverified package")
        assertEquals(Outcome.Failed(warning), model.state.value.actions.last?.outcome)
    }

    @Test
    fun theRingSectionExistsOnlyWhereRingUpdatesDo() = runTest {
        val desktop = FakeGraph()
        assertNull(FirmwareModel(desktop, backgroundScope).state.value.ring)

        val android = FakeGraph()
        android.firmware.ringUpdates = true
        android.firmware.packages.value = listOf(firmwarePackage("r", FirmwareTarget.Ring), firmwarePackage("g"))
        val model = FirmwareModel(android, backgroundScope)
        settle()
        assertEquals("r", model.state.value.ring?.selected?.id)
        assertEquals("g", model.state.value.glasses.selected?.id)
    }

    @Test
    fun wordingIsPlain() {
        assertEquals("Not reported yet", FirmwareText.version(null))
        assertEquals("1.5 MB", FirmwareText.size(1_500_000))
        assertEquals("Cannot be checked yet: needs a recorded update", FirmwareText.check(SafetyCheck("Model", CheckState.Unknown, "needs a recorded update")))
        assertTrue("turned off" in FirmwareText.REAL_FLASH_OFF && "simulator" in FirmwareText.REAL_FLASH_OFF)
    }
}
