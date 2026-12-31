package com.multiai.browser

import com.multiai.browser.data.export.MarkdownParser
import com.multiai.browser.data.export.RichMdBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {

    @Test
    fun parsesHeadingsQuotesTablesMathRulesAndCode() {
        val sample = """
            # Architecture Overview

            > Always measure before optimizing.

            | Engine | Language | Status |
            | :--- | :---: | ---: |
            | V8 | C++ | Stable |
            | SpiderMonkey | Rust/C++ | Active |

            ---

            $$
            E = mc^2
            $$

            ```kotlin
            fun sum(a: Int, b: Int) = a + b
            ```

            Final note.
        """.trimIndent()

        val blocks = MarkdownParser.parse(sample)
        assertEquals(7, blocks.size)
        assertTrue(blocks[0] is RichMdBlock.Heading)
        assertEquals("Architecture Overview", (blocks[0] as RichMdBlock.Heading).text)
        assertTrue(blocks[1] is RichMdBlock.Quote)
        val table = blocks[2] as RichMdBlock.Table
        assertEquals(listOf("Engine", "Language", "Status"), table.headers)
        assertEquals(2, table.rows.size)
        assertEquals(listOf("V8", "C++", "Stable"), table.rows[0])
        assertTrue(blocks[3] is RichMdBlock.Rule)
        assertEquals("E = mc^2", (blocks[4] as RichMdBlock.MathBlock).expression)
        val code = blocks[5] as RichMdBlock.Code
        assertEquals("kotlin", code.language)
        assertTrue(code.code.contains("fun sum"))
        assertTrue(blocks[6] is RichMdBlock.Prose)
    }
}
