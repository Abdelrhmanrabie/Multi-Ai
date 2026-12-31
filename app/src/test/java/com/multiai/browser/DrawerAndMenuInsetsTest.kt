package com.multiai.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r393: two things he reported, pinned so they cannot come back.
 *
 * Both were one-line-looking defects with a visible cause, and neither can be proved here - a Compose layout needs
 * a device. What can be proved is the source of the fix: the drawer's dismiss is not switched off, and no drop-down
 * menu is left without room for the navigation bar.
 */
class DrawerAndMenuInsetsTest {

    private fun source(path: String): String = File(sourceRoot(), path).readText()

    /** The directory that holds `com/multiai/browser`, found by walking up from the working directory. */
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
    fun theDrawersScrimCanBeTapped() {
        val screen = source("ui/BrowserScreen.kt")
        // Material3 guards the scrim's dismiss with the same flag that enables the edge swipe, so a permanently
        // false flag paints a scrim that ignores every tap. That was the report: tapping the empty space did
        // nothing, and a sheet that cannot be dismissed from outside reads as part of the page.
        assertFalse(
            "the drawer's gestures must not be switched off: that also switches the scrim's dismiss off",
            screen.contains("gesturesEnabled = false")
        )
        assertTrue(
            "the flag follows the open state, so the scrim dismisses while the sheet is open and the closed drawer " +
                "still does not capture the page's edge swipes",
            screen.contains("gesturesEnabled = isProviderDrawerOpen")
        )
        assertTrue("back still closes it", screen.contains("BackHandler(enabled = isProviderDrawerOpen)"))
    }

    @Test
    fun theSheetLeavesRoomForTheScrim() {
        val sheet = source("ui/components/ProviderDrawerSheet.kt")
        // A 320dp sheet on a 360dp phone leaves 40dp of scrim, which is why it looked like the page itself.
        assertFalse("the sheet must not take a fixed 320dp on every screen", sheet.contains(".width(320.dp)"))
        assertTrue(sheet.contains("LocalConfiguration"))
        assertTrue(sheet.contains("screenWidth * 0.86f"))
    }

    @Test
    fun everyDropDownMenuHasRoomForTheNavigationBar() {
        val ui = File(sourceRoot(), "ui")
        val files = ui.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()
        var menus = 0
        var insets = 0
        for (file in files) {
            val text = file.readText()
            // The declaration itself is not a call.
            if (text.contains("fun MenuBottomInset")) continue
            menus += Regex("DropdownMenu\\(").findAll(text).count()
            insets += Regex("MenuBottomInset\\(\\)").findAll(text).count()
        }
        assertTrue("the tree should still have menus to check", menus > 0)
        assertEquals(
            "every drop-down menu ends with the navigation-bar inset, or a row lands under the system edge: " +
                "$menus menus, $insets insets",
            menus,
            insets
        )
    }
}
