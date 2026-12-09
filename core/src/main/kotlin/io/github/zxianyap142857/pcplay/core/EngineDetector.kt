package io.github.zxianyap142857.pcplay.core

/**
 * Guesses a game's engine from the file names inside its folder.
 *
 * It only looks at names (and, when [readHeader] is given, the first bytes
 * of a few files). It never runs or opens game code.
 *
 * @param relativePaths paths relative to the game folder, using '/' as the separator.
 * @param readHeader optional reader that returns the first bytes of a file, or null.
 */
object EngineDetector {

    data class Result(val engine: Engine, val reason: String)

    fun detect(
        relativePaths: Collection<String>,
        readHeader: ((String) -> ByteArray?)? = null,
    ): Result {
        val paths = relativePaths.map { it.replace('\\', '/').trim('/') }.filter { it.isNotEmpty() }
        val lower = paths.map { it.lowercase() }
        val names = lower.map { it.substringAfterLast('/') }

        fun anyName(vararg n: String) = names.any { it in n }
        fun anyExt(vararg e: String) = names.any { name -> e.any { name.endsWith(".$it") } }
        fun anyPath(predicate: (String) -> Boolean) = lower.any(predicate)

        // Engines JoiPlay already runs are checked first, because their folders
        // also hold a Windows .exe that would otherwise look like "Windows program".
        if (anyPath { it == "renpy" || it.startsWith("renpy/") || it.contains("/renpy/") } || anyExt("rpa", "rpyc")) {
            return Result(Engine.RENPY, "Ren'Py files (.rpa / renpy folder)")
        }
        if (anyExt("rgssad", "rgss2a", "rgss3a", "rxdata", "rvdata", "rvdata2") ||
            anyName("rpg_core.js", "rmmz_core.js")
        ) {
            return Result(Engine.RPG_MAKER, "RPG Maker data files")
        }
        if (anyName("tyrano.js") || anyPath { it.contains("tyrano/") }) {
            return Result(Engine.TYRANO, "TyranoScript files")
        }

        // Native-engine candidates.
        if (anyExt("xp3")) return Result(Engine.KIRIKIRI, ".xp3 archives")
        if (anyExt("ypf")) return Result(Engine.YURIS, ".ypf archives")
        if (anyExt("ybn") && anyPath { it.startsWith("ysbin/") || it.contains("/ysbin/") }) {
            return Result(Engine.YURIS, "ysbin script folder")
        }
        if (anyName("nscript.dat", "nscr_sec.dat", "arc.nsa", "0.txt", "00.txt") &&
            !anyName("scene.pck")
        ) {
            return Result(Engine.NSCRIPTER, "NScripter script or .nsa archive")
        }

        // Windows-only engines with a known signature.
        if (anyName("scene.pck", "siglusengine.exe")) return Result(Engine.SIGLUS, "Scene.pck")
        if (anyName("bgi.exe")) return Result(Engine.BGI, "BGI.exe")
        if (anyExt("int") && anyExt("exe")) return Result(Engine.CATSYSTEM2, ".int archives")
        if (anyExt("pfs")) return Result(Engine.ARTEMIS, ".pfs archives")
        if (anyPath { it.contains("binaries/win64/") } && anyExt("pak")) {
            return Result(Engine.UNREAL, "Binaries/Win64 and .pak files")
        }
        if (anyName("unityplayer.dll", "globalgamemanagers", "data.unity3d")) {
            return Result(Engine.UNITY, "UnityPlayer.dll or Unity data files")
        }

        // Godot: a .pck whose first 4 bytes are "GDPC". Without a header reader
        // we accept a .pck that sits next to an .exe of the same name.
        val pcks = paths.filter { it.lowercase().endsWith(".pck") }
        for (pck in pcks) {
            val header = readHeader?.invoke(pck)
            if (header != null) {
                if (header.size >= 4 && header[0] == 'G'.code.toByte() && header[1] == 'D'.code.toByte() &&
                    header[2] == 'P'.code.toByte() && header[3] == 'C'.code.toByte()
                ) {
                    return Result(Engine.GODOT, "Godot .pck file")
                }
            } else {
                val base = pck.lowercase().removeSuffix(".pck")
                if (lower.contains("$base.exe")) return Result(Engine.GODOT, ".pck next to matching .exe")
            }
        }

        if (anyExt("exe")) return Result(Engine.WINDOWS_OTHER, "Windows .exe")
        return Result(Engine.UNKNOWN, "No known engine files")
    }
}
