package org.oncraft.multiplayer.model

enum class GameMode {
    SINGLE,        // один игрок
    TURN_BASED,    // по очереди (D&D)
    BG3,           // real-time with pause, инициатива
    ASYNC          // PBEM (play by email)
}
