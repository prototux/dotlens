package net.prototux.nothingeven.core.link

/**
 * How to find an Even R1 ring by scanning. It sits beside [ScanFilter] because every module that scans for a
 * ring sees :core:link (both platform adapters, the pairing screen, the ring driver); the ring's GATT table
 * stays in :device:g2 (`R1Gatt`).
 *
 * Name rule from evenapp v1 (`ble/Scanner.kt`, config key `ring.name_filter` = "R1"): the name contains "R1".
 * The exact advertised name, and whether the advert carries the vendor service `bae80001-...` (`RING.md`), are
 * unverified on hardware, so the filter requires neither a prefix nor a service. A ring that is asleep or held
 * by another central does not advertise (`RING.md`); reconnects therefore go to the paired address, not a scan.
 */
object R1Scan {
    const val NAME_MARK = "R1"

    val FILTER = ScanFilter(nameContains = setOf(NAME_MARK))
}
