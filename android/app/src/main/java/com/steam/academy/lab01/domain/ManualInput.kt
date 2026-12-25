package com.steam.academy.lab01.domain

/**
 * Con que se conduce dentro del modo manual.
 *
 * El reloj es un tercer MANDO del modo manual, no un tercer modo del robot: el
 * firmware descarta los "move" mientras este en modo brazalete
 * (case ORDEN_MOVE: if (!modoBrazalete ...)), y modo manual es exactamente
 * modoBrazalete = false. Por eso el reloj vive aqui, junto al joystick y la
 * cruceta, y no en el selector Brazalete/Manual.
 *
 * Sustituye al booleano useJoystick, que no daba para tres.
 */
enum class ManualInput {
    JOYSTICK,
    DPAD,
    WATCH,
    ;

    companion object {
        /** Lo guardado en DataStore; tolera valores desconocidos. */
        fun fromKey(key: String?): ManualInput? = entries.firstOrNull { it.name == key }
    }
}
