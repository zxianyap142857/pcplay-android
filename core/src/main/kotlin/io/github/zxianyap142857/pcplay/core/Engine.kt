package io.github.zxianyap142857.pcplay.core

/**
 * The add-on (plugin APK) family that runs a game. One family can serve
 * several engines: the Windows add-on runs every engine that only ships a
 * Windows .exe.
 */
enum class PluginFamily(val id: String, val displayName: String) {
    KIRIKIRI("kirikiri", "KiriKiri add-on"),
    YURIS("yuris", "YU-RIS add-on"),
    WINDOWS("windows", "Windows add-on (Wine + Box64)"),
    GODOT("godot", "Godot add-on"),
    NSCRIPTER("nscripter", "NScripter add-on"),

    /** Engines that JoiPlay already runs; this app does not launch them. */
    JOIPLAY("joiplay", "JoiPlay"),

    /** Nothing playable was found. */
    NONE("none", "None");

    companion object {
        fun fromId(id: String): PluginFamily? = entries.firstOrNull { it.id == id }
    }
}

/** A game engine the detector can recognise. The [id] is stored in the database, so never rename it. */
enum class Engine(val id: String, val displayName: String, val family: PluginFamily) {
    KIRIKIRI("kirikiri", "KiriKiri", PluginFamily.KIRIKIRI),
    YURIS("yuris", "YU-RIS", PluginFamily.YURIS),
    NSCRIPTER("nscripter", "NScripter", PluginFamily.NSCRIPTER),
    GODOT("godot", "Godot", PluginFamily.GODOT),

    SIGLUS("siglus", "Siglus", PluginFamily.WINDOWS),
    BGI("bgi", "BGI / Ethornell", PluginFamily.WINDOWS),
    CATSYSTEM2("catsystem2", "CatSystem2", PluginFamily.WINDOWS),
    ARTEMIS("artemis", "Artemis", PluginFamily.WINDOWS),
    UNITY("unity", "Unity (Windows)", PluginFamily.WINDOWS),
    UNREAL("unreal", "Unreal (experimental)", PluginFamily.WINDOWS),
    WINDOWS_OTHER("windows", "Windows program", PluginFamily.WINDOWS),

    RENPY("renpy", "Ren'Py", PluginFamily.JOIPLAY),
    RPG_MAKER("rpgmaker", "RPG Maker", PluginFamily.JOIPLAY),
    TYRANO("tyrano", "TyranoScript", PluginFamily.JOIPLAY),

    UNKNOWN("unknown", "Unknown", PluginFamily.NONE);

    companion object {
        fun fromId(id: String): Engine = entries.firstOrNull { it.id == id } ?: UNKNOWN
    }
}
