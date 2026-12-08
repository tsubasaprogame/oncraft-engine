package org.oncraft.editor

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runSkikoComposeUiTest

/**
 * Headless Compose Desktop test host for the editor shell.
 *
 * The size mirrors the real editor window; no window or GPU surface is opened.
 */
@OptIn(ExperimentalTestApi::class)
fun editorUiTest(block: ComposeUiTest.() -> Unit) =
    runSkikoComposeUiTest(size = Size(1420f, 900f)) { block() }
