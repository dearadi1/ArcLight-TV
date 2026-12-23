package me.dearadi.yingjian.ui

import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.compose.ui.geometry.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CardMenuInstrumentedTest {
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER
    private val delayMs = ViewConfiguration.getLongPressTimeout().toLong()
    private val card = Any()
    private val rect = Rect(10f, 30f, 170f, 290f)
    private var clicks = 0
    private var actions = 0
    private val favorite = CardOption("收藏", Mark.HEART) { actions++ }
    private val folder = CardOption("删除文件夹", Mark.TRASH, true, "删除 2 集") { actions += 2 }
    private fun key(code: Int = ok, down: Boolean = true, elapsed: Long = 0L,
                    repeat: Int = 0, flags: Int = 0) =
        KeyEvent(100, 100 + elapsed, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
            code, repeat, 0, -1, 0, flags)
    private fun CardMenuState.send(event: KeyEvent) = intercept(event) ||
        press(card, event, { rect }, { clicks++ }) { listOf(favorite, folder) }
    private fun CardMenuState.tap(code: Int = ok) {
        send(key(code))
        send(key(code, false, 12))
    }

    @Test fun onlyConfirmKeysOpenMenuAndShortPressExecutesExactlyOnce() = runBlocking {
        val menu = CardMenuState(this)
        for (code in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MENU,
                KeyEvent.KEYCODE_TV_CONTENTS_MENU, KeyEvent.KEYCODE_SPACE)) {
            assertFalse(menu.send(key(code)))
            assertFalse(menu.send(key(code, false, delayMs + 50)))
            assertFalse(menu.showing)
        }
        menu.tap()
        menu.tap(KeyEvent.KEYCODE_ENTER)
        menu.tap(KeyEvent.KEYCODE_NUMPAD_ENTER)
        assertEquals(3, clicks)
        menu.send(key())
        menu.send(key(down = false, flags = KeyEvent.FLAG_CANCELED))
        menu.send(key())
        assertFalse(menu.send(key(KeyEvent.KEYCODE_BACK)))
        menu.send(key(down = false, elapsed = delayMs + 10))
        menu.send(key())
        menu.detach(card)
        menu.send(key(down = false, elapsed = delayMs + 10))
        assertFalse(menu.showing)
        assertEquals(3, clicks)
        assertEquals(0, actions)
    }

    @Test fun menuShortcutReturnsToTheTabWithoutInvokingAnOption() = runBlocking {
        val menu = CardMenuState(this)
        menu.send(key())
        menu.send(key(down = false, elapsed = delayMs + 2))
        assertTrue(menu.showing)
        assertFalse(menu.intercept(key(KeyEvent.KEYCODE_TV_CONTENTS_MENU)))
        assertFalse(menu.showing)
        assertEquals(0, actions)
        assertEquals(0, clicks)
    }

    @Test fun timedHoldWithoutRepeatsAndLateUpNeverActivateAnOption() = runBlocking {
        val menu = CardMenuState(this)
        menu.send(key())
        delay(delayMs + 80)
        assertEquals(rect, menu.anchor)
        assertTrue(menu.showing)
        menu.send(key(down = false, elapsed = delayMs + 80))
        assertTrue(menu.showing)
        assertEquals(0, actions)
        menu.tap()
        assertEquals(1, actions)
        menu.send(key())
        menu.send(key(down = false, elapsed = delayMs + 2))
        assertTrue(menu.showing)
        assertEquals(0, clicks)
        menu.detach(card)
        assertFalse(menu.showing)
    }

    @Test fun repeatedCenterEventsAndReleaseDoNotConfirmFolderDeletion() = runBlocking {
        val menu = CardMenuState(this)
        menu.send(key())
        menu.send(key(repeat = 1, flags = KeyEvent.FLAG_LONG_PRESS))
        repeat(8) { menu.send(key(repeat = it + 2, elapsed = delayMs + it * 40)) }
        menu.send(key(down = false, elapsed = delayMs + 500))
        assertTrue(menu.showing)
        assertEquals(0, clicks)
        assertEquals(0, actions)
        menu.tap(KeyEvent.KEYCODE_DPAD_DOWN)
        menu.tap()
        assertEquals("取消", menu.options[menu.index].title)
        menu.tap()
        assertEquals(0, actions)
        assertFalse(menu.showing)
        menu.send(key())
        menu.send(key(down = false, elapsed = delayMs + 1))
        menu.tap(KeyEvent.KEYCODE_DPAD_DOWN)
        menu.tap()
        menu.tap(KeyEvent.KEYCODE_DPAD_DOWN)
        menu.tap()
        assertEquals(2, actions)
        assertFalse(menu.showing)
    }
}
