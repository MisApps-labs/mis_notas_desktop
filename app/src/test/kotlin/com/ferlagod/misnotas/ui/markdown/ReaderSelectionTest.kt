// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 ferlagod
// Mis Notas — https://github.com/MisApps-labs/mis_notas_desktop

package com.ferlagod.misnotas.ui.markdown

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import com.ferlagod.misnotas.platform.Os
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable

/** El modo lectura permite seleccionar con el ratón y copiar, sin perder las casillas de las tareas. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ReaderSelectionTest {

    /** Portapapeles en memoria: la prueba no toca el del sistema. */
    private class FakeClipboard : Clipboard {
        var text: String? = null
        override val nativeClipboard: NativeClipboard get() = error("no disponible")
        override suspend fun getClipEntry(): ClipEntry? = null
        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            text = (clipEntry?.nativeClipEntry as? Transferable)?.getTransferData(DataFlavor.stringFlavor) as? String
        }
    }

    private val clipboard = FakeClipboard()
    private val toggled = mutableListOf<Int>()
    private var time = 0L

    private fun withReader(markdown: String, block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(600, 400) {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                MaterialTheme { MarkdownReader(markdown, Color.Blue, onToggleChecklist = { toggled += it }) }
            }
        }
        try {
            scene.settle()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.settle() = repeat(5) {
        time += 20
        render(time * 1_000_000)
    }

    private fun ImageComposeScene.pointer(type: PointerEventType, at: Offset, pressed: Boolean) {
        val button = if (type == PointerEventType.Move) null else PointerButton.Primary
        sendPointerEvent(type, at, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = pressed), button = button)
        settle()
    }

    private fun ImageComposeScene.drag(from: Offset, to: Offset) {
        pointer(PointerEventType.Move, from, pressed = false)
        pointer(PointerEventType.Press, from, pressed = true)
        for (step in 1..5) pointer(PointerEventType.Move, from + (to - from) * (step / 5f), pressed = true)
        pointer(PointerEventType.Release, to, pressed = false)
    }

    private fun ImageComposeScene.copy() {
        val mac = Os.current == Os.MAC
        for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
            sendKeyEvent(KeyEvent(Key.C, type, isCtrlPressed = !mac, isMetaPressed = mac))
            settle()
        }
    }

    @Test
    fun draggingSelectsSeveralBlocksAndCopiesThemWithLineBreaks() =
        withReader("Primera línea\nSegunda **negrita**\n- viñeta uno\n- viñeta dos") {
            drag(Offset(1f, 10f), Offset(590f, 390f))
            copy()
            assertEquals("Primera línea\nSegunda negrita\nviñeta uno\nviñeta dos", clipboard.text)
        }

    @Test
    fun tasksToggleOnClickButNotWhenSelectingTheirText() = withReader("- [ ] comprar pan") {
        drag(Offset(36f, 16f), Offset(300f, 16f))
        copy()
        assertEquals("comprar pan", clipboard.text)
        assertTrue("seleccionar no marca la tarea", toggled.isEmpty())

        val point = Offset(60f, 16f)
        time += 1_000
        pointer(PointerEventType.Press, point, pressed = true)
        pointer(PointerEventType.Release, point, pressed = false)
        assertEquals(listOf(0), toggled)
    }
}
