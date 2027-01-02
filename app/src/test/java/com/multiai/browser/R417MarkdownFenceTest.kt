package com.multiai.browser

import com.multiai.browser.data.export.MarkdownParser
import com.multiai.browser.data.export.RichMdBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r417: CommonMark fence and ATX-heading rules in MarkdownParser.
 *
 * The renderer used to close a fenced block on any line starting with ``` and to turn every line
 * starting with # into a heading, so code examples that show a Markdown fence broke the block and
 * lines like "#1 issue" or "#hashtag" became headings.
 */
class R417MarkdownFenceTest {

    @Test
    fun aLongerFenceKeepsInnerTripleBackticksInsideTheCodeBlock() {
        val md = """
            ````markdown
            Example:
            ```kotlin
            val x = 1
            ```
            ````
            After.
        """.trimIndent()
        val blocks = MarkdownParser.parse(md)
        val code = blocks.filterIsInstance<RichMdBlock.Code>().single()
        assertEquals("markdown", code.language)
        assertTrue(code.code.contains("```kotlin"))
        assertTrue(code.code.contains("```"))
        assertTrue(blocks.last() is RichMdBlock.Prose)
    }

    @Test
    fun tildeFencesWorkAndKeepBackticksAsContent() {
        val md = "~~~js\nconst a = 1;\n``` not a close\n~~~\noutside"
        val blocks = MarkdownParser.parse(md)
        val code = blocks.filterIsInstance<RichMdBlock.Code>().single()
        assertEquals("js", code.language)
        assertTrue(code.code.contains("``` not a close"))
        assertTrue(blocks.last() is RichMdBlock.Prose)
    }

    @Test
    fun aClosingFenceMustStartTheLineAndHaveNoTrailingText() {
        val md = "```python\nprint(1)\n``` trailing\nprint(2)\n```\nend"
        val blocks = MarkdownParser.parse(md)
        val code = blocks.filterIsInstance<RichMdBlock.Code>().single()
        assertEquals("python", code.language)
        assertTrue(code.code.contains("``` trailing"))
        assertTrue(code.code.contains("print(2)"))
        assertEquals("end", (blocks.last() as RichMdBlock.Prose).text)
    }

    @Test
    fun aShorterFenceDoesNotCloseALongerOne() {
        val md = "````text\n```\nstill code\n````"
        val blocks = MarkdownParser.parse(md)
        val code = blocks.filterIsInstance<RichMdBlock.Code>().single()
        assertTrue(code.code.contains("```"))
        assertTrue(code.code.contains("still code"))
    }

    @Test
    fun hashLinesWithoutASpaceStayProseAndSevenHashesAreNotAHeading() {
        val blocks = MarkdownParser.parse("#faq\n#1 issue\n####### seven\n## Real heading ##")
        assertEquals(2, blocks.size)
        val prose = blocks[0] as RichMdBlock.Prose
        assertTrue(prose.text.contains("#faq"))
        assertTrue(prose.text.contains("#1 issue"))
        assertTrue(prose.text.contains("####### seven"))
        val heading = blocks[1] as RichMdBlock.Heading
        assertEquals(2, heading.level)
        assertEquals("Real heading", heading.text)
    }

    @Test
    fun sixHashesStillMakeALevelSixHeading() {
        val block = MarkdownParser.parse("###### Six").single() as RichMdBlock.Heading
        assertEquals(6, block.level)
        assertEquals("Six", block.text)
    }

    @Test
    fun anUnclosedCodeFenceStillKeepsWhatWasWritten() {
        val blocks = MarkdownParser.parse("before\n```\nline one\nline two")
        assertEquals(2, blocks.size)
        assertTrue(blocks[0] is RichMdBlock.Prose)
        val code = blocks[1] as RichMdBlock.Code
        assertEquals("code", code.language)
        assertTrue(code.code.contains("line one"))
        assertTrue(code.code.contains("line two"))
    }
}
