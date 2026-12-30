package tv.arclight.ui

import android.view.KeyEvent
import tv.arclight.Page
import org.junit.Assert.*
import org.junit.Test

class TabShortcutTest {
    @Test fun theTvMarkerNeverLosesItsLabelDuringSlidesAndReversals() {
        val path = (0..320) + (320 downTo 155) + (155..400) + (400 downTo 0)
        for (step in path) {
            val position = step / 100f
            val weights = (0..4).map { tabWeight(it, position) }
            assertEquals(1f, weights.sum(), .0001f)
            assertTrue(weights.max() >= .5f)
            assertTrue(weights.count { it > 0f } <= 2)
            if (step % 100 == 0) assertEquals(1f, weights[step / 100])
        }
    }

    @Test fun theLabelHandoffStartsAtTheVisiblePositionEvenAfterSeveralQuickKeys() {
        val positions = listOf(0f, .21f, .5f, .76f, 1.1f, 1.25f, 1.12f, .97f, .5f, 0f)
        val home = positions.map { tabWeight(0, it) }
        assertEquals(.5f, home[2])
        assertTrue(home[1] > home[2] && home[2] > home[3])
        assertEquals(0f, home[4])
        assertEquals(home[2], home[8])
        assertEquals(home.first(), home.last())
    }

    @Test fun bottomTabsMoveByOneScreenInVisualOrderEvenWhenSkippingSeveralTabs() {
        val order = listOf(Page.HOME, Page.SEARCH, Page.LIBRARY, Page.SAVED, Page.SITES)
        for ((i, from) in order.withIndex()) {
            for ((j, to) in order.withIndex()) assertEquals(j.compareTo(i), tabDirection(from, to))
            for (other in listOf(Page.DETAIL, Page.PLAYER)) {
                assertEquals(0, tabDirection(from, other))
                assertEquals(0, tabDirection(other, from))
            }
        }
    }

    @Test fun movingAlongTabsOpensPagesAndKeepsFocusAboveTheContent() {
        val nav = TabNavigation()
        var page = Page.HOME
        val opened = mutableListOf<Page>()
        assertTrue(nav.shouldEnterContent(page))
        nav.focusChanged(Page.HOME, true)
        val path = listOf(Page.SEARCH, Page.LIBRARY, Page.SAVED, Page.SITES, Page.SAVED,
            Page.LIBRARY, Page.SEARCH, Page.HOME)
        for (tab in path) {
            val old = page
            nav.move(old, if (tab.ordinal > old.ordinal) 1 else -1, {
                nav.focusChanged(it, true)
                true
            }) { opened.add(it); page = it }
            nav.focusChanged(old, false)
            assertEquals(tab, page)
            assertEquals(tab, nav.focused)
            assertFalse(nav.shouldEnterContent(tab))
        }
        assertEquals(path, opened)
        nav.focusChanged(Page.HOME, false)
        assertNull(nav.focused)
        assertEquals(Page.HOME, page)
        assertTrue(nav.shouldEnterContent(Page.HOME))
    }

    @Test fun returningToTheActiveTabDoesNotReopenOrResetIt() {
        val nav = TabNavigation()
        repeat(3) {
            nav.focusChanged(Page.SAVED, true)
            assertFalse(nav.shouldEnterContent(Page.SAVED))
            nav.focusChanged(Page.SAVED, false)
        }
        assertTrue(nav.shouldEnterContent(Page.DETAIL))
    }

    @Test fun delayedFirstCardNeverStealsFocusFromAnExplicitMenuCommand() {
        val nav = TabNavigation()
        val initial = nav.jumpNumber
        assertTrue(nav.enterHomeShelf(initial, false))
        nav.focusChanged(Page.HOME, true)
        assertTrue(nav.enterHomeShelf(initial, true))
        assertFalse(nav.enterHomeShelf(initial, false))
        nav.jumpToTop()
        assertFalse(nav.enterHomeShelf(initial, true))
        nav.focusChanged(Page.HOME, false)
        assertFalse(nav.enterHomeShelf(initial, false))
        assertTrue(nav.enterHomeShelf(nav.jumpNumber, false))
    }

    @Test fun edgesAndRejectedFocusDoNotSwitchTabs() {
        val nav = TabNavigation()
        nav.move(Page.HOME, -1, { true }) { fail("left edge") }
        nav.move(Page.SITES, 1, { true }) { fail("right edge") }
        nav.move(Page.SEARCH, 1, { false }) { fail("no focus") }
    }

    @Test fun menuOnlyGoesToTheTabBarOnTheFiveMainPages() {
        val pages = setOf(Page.HOME, Page.SEARCH, Page.LIBRARY, Page.SAVED, Page.SITES)
        listOf(KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_TV_CONTENTS_MENU, KeyEvent.KEYCODE_TV_MEDIA_CONTEXT_MENU)
            .forEach { code -> assertEquals(pages, Page.entries.filter { it.handlesMenu(code) }.toSet()) }
    }

    @Test fun backNavigationAndSystemKeysKeepTheirExistingMeaning() {
        for (code in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_SETTINGS,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) {
            assertTrue(Page.entries.none { it.handlesMenu(code) })
        }
    }

    @Test fun longUpIsAvailableWhenTheSystemTakesMenu() {
        assertFalse(Page.HOME.handlesMenu(KeyEvent.KEYCODE_DPAD_UP))
        assertTrue(Page.HOME.handlesMenu(KeyEvent.KEYCODE_DPAD_UP, 1))
        assertTrue(Page.SAVED.handlesMenu(KeyEvent.KEYCODE_DPAD_UP, 4))
        assertFalse(Page.PLAYER.handlesMenu(KeyEvent.KEYCODE_DPAD_UP, 1))
        assertFalse(Page.DETAIL.handlesMenu(KeyEvent.KEYCODE_DPAD_UP, 1))
        assertFalse(Page.SEARCH.handlesMenu(KeyEvent.KEYCODE_DPAD_DOWN, 1))
    }
}
