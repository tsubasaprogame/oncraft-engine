package org.oncraft.ui.desktop.combat

internal fun resumeAfterTurnStart(started: Boolean, resume: () -> Unit): Boolean {
    if (started) resume()
    return started
}
