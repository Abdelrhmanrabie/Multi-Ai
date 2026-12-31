package com.multiai.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r396: the compare dialog's choosers, pinned at the level a JVM test can see.
 *
 * The defect was a layout one - every provider in the build drawn as a chip in a single Row, twice - so the only
 * thing a test without a device can hold is the rule that caused it: one control per provider in a Row. The sheet's
 * appearance needs his eyes; this keeps the shape from going back.
 */
class CompareDialogLayoutTest {

    private fun source(path: String): String = File(sourceRoot(), path).readText()

    private fun sourceRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "app/src/main/java/com/multiai/browser")
            if (candidate.isDirectory) return candidate
            val nested = File(dir, "src/main/java/com/multiai/browser")
            if (nested.isDirectory) return nested
            dir = dir.parentFile
        }
        throw AssertionError("the source root was not found above ${System.getProperty("user.dir")}")
    }

    @Test
    fun theDialogDoesNotDrawOneControlPerProvider() {
        val dialog = source("ui/CompareDialog.kt")
        assertFalse(
            "a chip per provider in a Row is what crushed the labels: this build has 172 providers",
            dialog.contains("FilterChip(")
        )
        // Two choosers per layout branch - one stacked, one side by side - plus the declaration itself.
        assertEquals(
            "both sides use the same chooser, in both layouts, so they cannot drift apart",
            4,
            Regex("ProviderChooser\\(").findAll(dialog).count() - 1
        )
        assertEquals(
            "and each layout branch names a Left and a Right",
            4,
            Regex("label = \"Left\"|label = \"Right\"").findAll(dialog).count()
        )
    }

    @Test
    fun theChoosersStackWhenTheSheetIsNarrow() {
        val dialog = source("ui/CompareDialog.kt")
        assertTrue("the layout has to adapt to the width it is given", dialog.contains("BoxWithConstraints"))
        assertTrue("two choosers side by side need the room for two", dialog.contains("maxWidth < 380.dp"))
        assertTrue("and stack when there is not", dialog.contains("Column(verticalArrangement = Arrangement.spacedBy(8.dp))"))
    }

    @Test
    fun theChooserListKeepsItsLastRowAboveTheNavigationBar() {
        val dialog = source("ui/CompareDialog.kt")
        assertTrue("a 172-row menu needs its own height cap", dialog.contains("heightIn(max = 320.dp)"))
        assertEquals(
            "one menu, one navigation-bar inset",
            Regex("DropdownMenu\\(").findAll(dialog).count(),
            Regex("MenuBottomInset\\(\\)").findAll(dialog).count()
        )
    }

    @Test
    fun thePromptFieldIsStillFullWidthAndTheSheetSizedToItsContent() {
        val dialog = source("ui/CompareDialog.kt")
        assertTrue(dialog.contains("label = { Text(\"Prompt\") }"))
        assertTrue("the sheet may not open taller than its content", dialog.contains("heightIn(max = 640.dp)"))
        assertTrue(dialog.contains("fillMaxWidth(0.95f)"))
    }
}
