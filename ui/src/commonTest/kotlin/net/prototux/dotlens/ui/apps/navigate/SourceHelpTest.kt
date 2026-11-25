package net.prototux.dotlens.ui.apps.navigate

import net.prototux.dotlens.ui.model.NavSource
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourceHelpTest {
    /** D44 moved Navigate's servers to Providers: the steps must not send the user to fields this screen lost. */
    @Test
    fun ownRoutingPointsToProvidersNotToUrlFields() {
        val steps = SourceHelp.steps(NavSource.Own).joinToString(" ")
        assertTrue("Providers" in steps, steps)
        assertFalse("URL" in steps || "below" in steps, steps)
    }
}
