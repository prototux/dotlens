package net.prototux.nothingeven.device.g2.surface

import net.prototux.nothingeven.core.device.Container
import net.prototux.nothingeven.device.g2.protocol.HubMessages

/**
 * What a G2 EvenHub page may hold (`G2_BLE_PROTOCOL.md` §6.1, §7; the SDK caps). A page that breaks a rule is
 * acked but not painted, so [EvenHubSurface] refuses it before anything is sent and says why in plain words.
 */
internal object HubPageRules {
    const val MAX_IMAGES = 4
    const val MAX_TEXTS = HubMessages.MAX_TEXT_CONTAINERS
    const val MAX_CONTAINERS = 12

    /**
     * §7.2: 288x144 is the SDK cap ("imgmax"); g2cc's renderer kept to 129 rows because 130-144 was only probed
     * through the SDK, not over direct BLE. Unverified on our path.
     */
    const val MAX_IMAGE_WIDTH = 288
    const val MAX_IMAGE_HEIGHT = 144

    /** §6.1: names are at most 16 characters; a malformed image name once drew an unexplained `e0-02` (§5). */
    const val MAX_NAME = 16

    fun problems(containers: List<Container>): List<String> = buildList {
        val texts = containers.count { it is Container.Text }
        val images = containers.filterIsInstance<Container.Image>()
        if (texts == 0) add("the page needs a text container (the G2 does not paint a page without one)")
        if (texts > MAX_TEXTS) add("$texts text containers, the G2 shows at most $MAX_TEXTS")
        if (images.size > MAX_IMAGES) add("${images.size} image containers, the G2 shows at most $MAX_IMAGES")
        if (containers.size > MAX_CONTAINERS) add("${containers.size} containers, the G2 shows at most $MAX_CONTAINERS")
        val capturing = containers.filter { it.captureEvents }
        if (capturing.size != 1) add("${capturing.size} containers receive input, the G2 needs exactly one")
        capturing.filterIsInstance<Container.Image>().forEach { add("image ${it.id} cannot receive input, only a text or list can") }
        if (containers.map { it.id }.toSet().size != containers.size) add("two containers share an id")
        containers.forEach { addAll(problems(it)) }
    }

    private fun problems(c: Container): List<String> = buildList {
        val r = c.rect
        if (c.name.isEmpty() || c.name.length > MAX_NAME) add("container ${c.id}: its name must have 1 to $MAX_NAME characters")
        if (c.id < 0) add("container ${c.id}: ids cannot be negative")
        if (r.width <= 0 || r.height <= 0) add("container ${c.id} is empty (${r.width}x${r.height})")
        if (r.x < 0 || r.y < 0 || r.x + r.width > HubMessages.WIDTH || r.y + r.height > HubMessages.HEIGHT) {
            add("container ${c.id} lies outside the ${HubMessages.WIDTH}x${HubMessages.HEIGHT} display")
        }
        if (c is Container.Image && (r.width > MAX_IMAGE_WIDTH || r.height > MAX_IMAGE_HEIGHT)) {
            add("image ${c.id} is ${r.width}x${r.height}, the G2 shows at most ${MAX_IMAGE_WIDTH}x$MAX_IMAGE_HEIGHT per image")
        }
        if (c is Container.ListBox && c.items.isEmpty()) add("list ${c.id} has no items")
    }
}
