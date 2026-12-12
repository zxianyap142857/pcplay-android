package io.github.zxianyap142857.pcplay.core

/**
 * Which add-on runs a game. Most games use the add-on made for their engine
 * ([NATIVE]). Games that lock their data with their own Windows code (for
 * example a KiriKiri game with a .tpm plugin, or a YU-RIS game with its own
 * key) can be switched to the Windows add-on, which runs the game's own .exe
 * and plugins under Wine.
 *
 * The [id] is stored in game profiles, so never rename it.
 */
enum class GameRunner(val id: String, val label: String, val detail: String) {
    NATIVE("native", "Engine add-on", "Fast and light. Use this unless the game does not start."),
    WINDOWS(
        "windows",
        "Windows add-on",
        "Runs the game's own Windows program. For games the engine add-on cannot open. Slower, uses more battery.",
    ),
    ;

    companion object {
        /** Profile key (see docs/ADDON_CONTRACT.md). */
        const val PROFILE_KEY = "runner"
        val DEFAULT = NATIVE

        fun fromId(id: String?): GameRunner? = entries.firstOrNull { it.id == id }

        /** True when the person can choose between the engine add-on and the Windows add-on. */
        fun canChoose(engine: Engine): Boolean = engine.family !in NO_CHOICE_FAMILIES

        /**
         * The add-on family to start: the Windows add-on when chosen for an
         * engine that has its own add-on, otherwise the engine's own family.
         */
        fun familyFor(engine: Engine, runner: GameRunner?): PluginFamily =
            if (runner == WINDOWS && canChoose(engine)) PluginFamily.WINDOWS else engine.family

        /**
         * Every engine with its own add-on can also use the Windows add-on, so
         * a new engine add-on (for example YU-RIS) gets the choice without a
         * change here. JoiPlay engines (RPG Maker, Ren'Py, TyranoScript) too:
         * PCPlay does not launch them itself, but their Windows program can
         * run in the Windows add-on.
         */
        private val NO_CHOICE_FAMILIES = setOf(PluginFamily.WINDOWS, PluginFamily.NONE)
    }
}
