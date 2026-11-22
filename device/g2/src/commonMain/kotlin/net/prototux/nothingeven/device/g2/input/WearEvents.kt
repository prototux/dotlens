package net.prototux.nothingeven.device.g2.input

import g2.onboarding.OnboardingDataPackage
import g2.onboarding.eOnboardingEvent

/**
 * Wear reports: `10-01` onboarding EVENT GLS_WEAR_STATUS (`onboarding.proto`). That the firmware sends it outside
 * onboarding, and with wear detection (`Wear_Detection_Setting`, g2_setting f5) off, is unverified on hardware;
 * expectbugs §5 says custom firmware exposes on/off-head events, so stock may not.
 */
object WearEvents {
    /** True when worn, false when taken off, null when [p] is no wear report. */
    fun decode(p: OnboardingDataPackage): Boolean? {
        val event = p.event?.takeIf { it.event == eOnboardingEvent.GLS_WEAR_STATUS } ?: return null
        // eventParam != 0 meaning "worn" is inferred from the name, unverified on hardware.
        return event.eventParam != 0
    }
}
