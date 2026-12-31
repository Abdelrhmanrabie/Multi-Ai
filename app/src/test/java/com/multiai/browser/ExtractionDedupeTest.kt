package com.multiai.browser

import com.multiai.browser.scraper.TranscriptExtractor
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The extraction pipeline used to append the same DOM node once per scroll pass, so a real Gemini
 * export contained runs of up to five identical turns and the provider's own speaker label inside
 * the message text. These tests feed the parser the shape that produced those files.
 */
class ExtractionDedupeTest {

    private fun textSegment(text: String): String =
        "{\"type\":\"text\",\"content\":${JSONObject.quote(text)}}"

    private fun message(role: String, vararg texts: String): String =
        "{\"role\":\"$role\",\"segments\":[${texts.joinToString(",") { textSegment(it) }}]}"

    private fun transcript(vararg messages: String) = TranscriptExtractor.parseEvaluateJavascriptResult(
        rawEvalResult = JSONObject.quote(
            "{\"title\":\"T\",\"url\":\"https://gemini.google.com/app/x\"," +
                "\"messages\":[${messages.joinToString(",")}]}"
        ),
        providerId = "gemini",
        providerLabel = "Gemini #1",
        fallbackUrl = "https://gemini.google.com/app/x",
        fallbackTitle = "T"
    )

    @Test
    fun theSameTurnCapturedOnSeveralScrollPassesIsKeptOnce() {
        val user = "جوجل ستوديو هو اللي هيعمل كل ده"
        val parsed = transcript(
            message("user", user),
            message("user", user),
            message("user", user),
            message("user", user),
            message("user", user)
        )
        assertEquals("five identical captures must collapse to one turn", 1, parsed.messages.size)
    }

    @Test
    fun aFullExchangeCollapsesToTwoTurns() {
        val parsed = transcript(
            message("user", "السؤال"),
            message("user", "السؤال"),
            message("assistant", "الجواب"),
            message("assistant", "الجواب"),
            message("assistant", "الجواب")
        )
        assertEquals(2, parsed.messages.size)
        assertEquals("user", parsed.messages[0].role)
        assertEquals("assistant", parsed.messages[1].role)
    }

    @Test
    fun geminiSpeakerLabelsDoNotEnterTheMessageText() {
        val parsed = transcript(
            message("user", "##### طلبك ما هو أفضل نهج؟"),
            message("assistant", "###### قال Gemini ابدأ بالنسخة الأبسط.")
        )
        assertEquals(2, parsed.messages.size)
        assertEquals("ما هو أفضل نهج؟", parsed.messages[0].segments.single().content)
        assertEquals("ابدأ بالنسخة الأبسط.", parsed.messages[1].segments.single().content)
        assertFalse(parsed.messages[0].segments.single().content.contains("طلبك"))
        assertFalse(parsed.messages[1].segments.single().content.contains("قال Gemini"))
    }

    @Test
    fun aLabelOnItsOwnNeverBecomesATurn() {
        val parsed = transcript(
            message("user", "##### طلبك"),
            message("assistant", "###### قال Gemini")
        )
        assertTrue("a label with no content must not become a message", parsed.messages.isEmpty())
    }

    @Test
    fun theTruncatedPreviewAboveTheFullTextIsDropped() {
        val full = "هذا برومبت شامل ومباشر لتنسخه كما هو وترسله إلى جوجل ستوديو"
        val parsed = transcript(
            message("user", "##### طلبك هذا برومبت شامل ومباشر…\n$full")
        )
        assertEquals(1, parsed.messages.size)
        assertEquals(full, parsed.messages.single().segments.single().content)
    }

    @Test
    fun aCaptureThatOnlySawTheOpeningLineIsReplacedByTheFullTurn() {
        val full = "هذا برومبت شامل ومباشر لتنسخه كما هو وترسله إلى جوجل ستوديو\n\nثم انتظر النتيجة."
        val parsed = transcript(
            message("assistant", "###### قال Gemini هذا برومبت شامل ومباشر لتنسخه كما هو وترسله إلى جوجل ستوديو"),
            message("assistant", full)
        )
        assertEquals("the opening line must not survive as its own turn", 1, parsed.messages.size)
        assertEquals(full, parsed.messages.single().segments.single().content)
    }

    @Test
    fun aGenuineRepeatThatIsNotAdjacentIsKept() {
        val parsed = transcript(
            message("user", "continue"),
            message("assistant", "done"),
            message("user", "continue")
        )
        assertEquals("a user really can send the same thing twice", 3, parsed.messages.size)
    }

    @Test
    fun everyTurnCarriesItsRole() {
        val parsed = transcript(
            message("user", "السؤال"),
            message("assistant", "الجواب")
        )
        val markdown = parsed.markdownContent
        val turnOne = markdown.indexOf("### Turn 1")
        val turnTwo = markdown.indexOf("### Turn 2")
        assertTrue("turn 1 must not be before turn 2", turnOne in 0 until turnTwo)
        assertTrue(
            "the user turn must say it is the user turn",
            markdown.substring(turnOne, turnTwo).contains("**User**")
        )
        assertTrue(
            "the assistant turn must say it is the assistant turn",
            markdown.substring(turnTwo).contains("**Assistant**")
        )
    }

    @Test
    fun theHeaderRecordsHowTheExtractionRan() {
        val parsed = transcript(message("user", "x"))
        assertTrue(
            "the header must say which extraction path produced the file: ${parsed.markdownContent}",
            parsed.markdownContent.contains("- **Extraction**: dom_hydrated (heuristic fallback: no)")
        )
    }

    @Test
    fun theDroppedDuplicatesAreCountedAndReported() {
        val user = "نفس الرسالة"
        val parsed = transcript(
            message("user", user),
            message("user", user),
            message("user", user),
            message("assistant", "رد")
        )
        assertEquals(4, parsed.rawMessageCount)
        assertEquals(2, parsed.duplicateMessageCount)
        assertEquals(2, parsed.messages.size)
        assertTrue(
            "the header must say how many captures were dropped: ${parsed.markdownContent}",
            parsed.markdownContent.contains("2 duplicate captures dropped")
        )
    }

    @Test
    fun theMessageCountInTheHeaderMatchesTheDedupedTurns() {
        val parsed = transcript(
            message("user", "one"),
            message("user", "one"),
            message("assistant", "two")
        )
        assertTrue(parsed.markdownContent.contains("- **Messages**: 2"))
    }
}
