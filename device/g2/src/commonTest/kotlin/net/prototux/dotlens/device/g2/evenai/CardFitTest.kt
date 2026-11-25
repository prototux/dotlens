package net.prototux.nothingeven.device.g2.evenai

import net.prototux.nothingeven.core.device.CardList
import net.prototux.nothingeven.core.device.SkillCard
import net.prototux.nothingeven.core.device.TodoEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CardFitTest {
    private val ids = AiIds(turn = 1, id = 3)

    @Test
    fun aLongTodoListIsCutToFitTheReplyBudget() {
        val todos = List(40) { TodoEntry("task $it " + "x".repeat(200)) }
        val info = EvenAiCards.v241(SkillCard.Items(1, "Tasks", CardList.Todos(todos)), ids)
        assertTrue(info.encode().size <= CardFit.MAX_BYTES, "${info.encode().size} B")
        val sent = info.itemListUi!!.todoList!!.items
        assertTrue(sent.size in 1..CardFit.MAX_ITEMS)
        assertTrue(sent.all { it.title.size <= CardFit.FIELD_BYTES })
        assertEquals("task 0 ", sent.first().title.utf8().take(7))
    }

    @Test
    fun aSmallCardIsSentAsItIs() {
        val info = EvenAiCards.v241(SkillCard.Items(1, "Tasks", CardList.Todos(listOf(TodoEntry("milk"), TodoEntry("eggs")))), ids)
        assertEquals(listOf("milk", "eggs"), info.itemListUi!!.todoList!!.items.map { it.title.utf8() })
    }
}
