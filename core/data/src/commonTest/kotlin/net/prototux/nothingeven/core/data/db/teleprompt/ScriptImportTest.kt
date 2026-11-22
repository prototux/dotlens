package net.prototux.nothingeven.core.data.db.teleprompt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ScriptImportTest {
    private fun ok(name: String, text: String) = assertIs<ScriptImportResult.Ok>(ScriptImport.read(name, text))

    @Test
    fun plainTextIsKeptAsWrittenWithTheFileNameAsTitle() {
        val r = ok("Wedding Toast.TXT", "﻿First line\r\nsecond   line\r\n\r\n")
        assertEquals("Wedding Toast", r.title)
        assertEquals("First line\nsecond   line", r.body)
    }

    @Test
    fun markdownIsFlattenedToWhatIsReadAloud() {
        val md = """
            ---
            author: me
            ---
            # The *big* talk

            Welcome to **this** talk about `G2` glasses,
            written over two lines. ![logo](logo.png)

            > A quote from [the docs](https://example.org).

            - first point
            - [x] second point
            1. third point

            Some snake_case_words and _emphasis_ and ~~gone~~ text.<br/>
            <!-- a note to self -->
            ```
            code stays
            ```
            ***
            [ref]: https://example.org
        """.trimIndent()
        val r = ok("talk.md", md)
        assertEquals("The big talk", r.title)
        assertEquals(
            """
            The big talk

            Welcome to this talk about G2 glasses, written over two lines.

            A quote from the docs.

            first point
            second point
            third point

            Some snake_case_words and emphasis and gone text.

            code stays
            """.trimIndent(),
            r.body,
        )
    }

    @Test
    fun markdownWithoutAHeadingIsNamedAfterItsFile() {
        assertEquals("notes", ok("dir/notes.markdown", "Just text.").title)
        assertEquals("Script", ok(".md", "x").title)
    }

    @Test
    fun otherFilesAndHugeOnesAreRefused() {
        assertIs<ScriptImportResult.Refused>(ScriptImport.read("slides.pdf", "x"))
        assertIs<ScriptImportResult.Refused>(ScriptImport.read("readme", "x"))
        assertIs<ScriptImportResult.Refused>(ScriptImport.read("big.txt", "a".repeat(ScriptImport.MAX_CHARS + 1)))
    }
}
