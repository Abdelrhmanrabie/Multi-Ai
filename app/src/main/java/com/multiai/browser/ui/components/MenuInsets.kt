package com.multiai.browser.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * r393: the room a drop-down menu needs at its bottom edge.
 *
 * The app draws edge to edge, so a popup that reaches the bottom of the screen reaches into the navigation bar.
 * Material3's menu places itself against its anchor and does not always know that, and he reported the result on
 * the overflow menu: the last entry, About, had its lower half under the system edge and could not be scrolled
 * into view.
 *
 * This is a spacer at the end of a menu's content, sized to the navigation bar. The menu's own scroll then has
 * somewhere to take the last row, and the row stops at the bar instead of under it. It is placed inside the
 * content rather than on the menu's modifier on purpose: a modifier on the menu moves the popup, which is the
 * anchor's business, while padding inside it only shortens the list.
 *
 * A menu that is already clear of the bar gets the same space, which is the cost of not measuring the popup from
 * here. It is the safe direction: a few dp of empty menu, never a row under the system edge.
 */
@Composable
fun MenuBottomInset() {
    val navigationBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    if (navigationBar > 0.dp) {
        Spacer(modifier = Modifier.height(navigationBar))
    }
}
