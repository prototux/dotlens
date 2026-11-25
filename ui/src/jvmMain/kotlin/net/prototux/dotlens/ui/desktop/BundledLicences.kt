package net.prototux.nothingeven.ui.desktop

import kotlinx.coroutines.CancellationException
import net.prototux.nothingeven.ui.resources.Res

/** A bundled font and its licence; [text] is null when the file could not be read from the resources. */
data class BundledLicence(val name: String, val licence: String, val text: String?)

/**
 * The fonts' OFL texts, shipped next to them in composeResources/font (the OFL requires the licence to travel
 * with the font), for the desktop's Licences dialog.
 */
suspend fun bundledFontLicences(): List<BundledLicence> = FONTS.map { (name, file) ->
    val text = try {
        Res.readBytes("font/$file").decodeToString()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // MissingResourceException or an I/O error: the dialog names the licence without its text.
        null
    }
    BundledLicence(name, OFL, text)
}

private const val OFL = "SIL Open Font License 1.1"

private val FONTS = listOf("Doto" to "doto_ofl.txt", "Hanken Grotesk" to "hanken_grotesk_ofl.txt")
