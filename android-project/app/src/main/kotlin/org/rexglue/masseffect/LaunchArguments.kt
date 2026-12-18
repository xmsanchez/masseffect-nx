package org.rexglue.masseffect

/**
 * Command-line arguments for the game's SDL_main, taken from the launch intent's "args" extra so a test run can
 * pass cvars, e.g. `adb shell am start -n org.rexglue.masseffect/.MassEffectActivity --es args "--log_level=debug"`.
 * Splits on whitespace; a double-quoted part keeps its spaces (paths on the SD card can contain them).
 */
fun parseLaunchArguments(raw: String?): Array<String> {
    if (raw.isNullOrBlank()) return emptyArray()
    val arguments = mutableListOf<String>()
    val current = StringBuilder()
    var inQuotes = false
    var hasToken = false
    for (character in raw) {
        when {
            character == '"' -> {
                inQuotes = !inQuotes
                hasToken = true
            }
            character.isWhitespace() && !inQuotes -> {
                if (hasToken) arguments += current.toString()
                current.clear()
                hasToken = false
            }
            else -> {
                current.append(character)
                hasToken = true
            }
        }
    }
    if (hasToken) arguments += current.toString()
    return arguments.toTypedArray()
}
