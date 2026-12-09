package io.github.zxianyap142857.pcplay.core

import org.junit.Assert.assertEquals
import org.junit.Test

class EngineDetectorTest {
    private fun detect(vararg files: String) = EngineDetector.detect(files.toList()).engine

    @Test fun kirikiri() = assertEquals(Engine.KIRIKIRI, detect("game.exe", "data.xp3", "patch.xp3"))
    @Test fun nscripter() = assertEquals(Engine.NSCRIPTER, detect("nscript.dat", "arc.nsa", "onscripter.exe"))
    @Test fun siglus() = assertEquals(Engine.SIGLUS, detect("SiglusEngine.exe", "Scene.pck", "Gameexe.dat"))
    @Test fun siglusNotGodot() = assertEquals(Engine.SIGLUS, detect("Game.exe", "Scene.pck"))
    @Test fun bgi() = assertEquals(Engine.BGI, detect("BGI.exe", "data01000.arc"))
    @Test fun catSystem() = assertEquals(Engine.CATSYSTEM2, detect("game.exe", "scene.int", "image.int"))
    @Test fun artemis() = assertEquals(Engine.ARTEMIS, detect("game.exe", "root.pfs"))
    @Test fun yuris() = assertEquals(Engine.YURIS, detect("game.exe", "pac/bn.ypf"))
    @Test fun yurisLooseScripts() = assertEquals(Engine.YURIS, detect("game.exe", "ysbin/yst00000.ybn", "ysbin/ysc.ybn"))
    @Test fun yurisHasOwnAddon() = assertEquals(PluginFamily.YURIS, EngineDetector.detect(listOf("game.exe", "bn.ypf")).engine.family)
    @Test fun unity() = assertEquals(Engine.UNITY, detect("Game.exe", "UnityPlayer.dll", "Game_Data/globalgamemanagers"))
    @Test fun unreal() = assertEquals(Engine.UNREAL, detect("Game.exe", "Game/Binaries/Win64/Game.exe", "Game/Content/Paks/Game.pak"))
    @Test fun renpyIsJoiPlay() = assertEquals(PluginFamily.JOIPLAY, EngineDetector.detect(listOf("DDLC.exe", "game/scripts.rpa", "renpy/main.py")).engine.family)
    @Test fun rpgMakerMv() = assertEquals(Engine.RPG_MAKER, detect("Game.exe", "www/js/rpg_core.js"))
    @Test fun otherExe() = assertEquals(Engine.WINDOWS_OTHER, detect("start.exe", "data.bin"))
    @Test fun nothing() = assertEquals(Engine.UNKNOWN, detect("readme.txt"))
    @Test fun windowsSeparators() = assertEquals(Engine.KIRIKIRI, detect("sub\\data.xp3"))

    @Test fun godotByHeader() {
        val r = EngineDetector.detect(listOf("game.exe", "game.pck")) { "GDPC....".toByteArray() }
        assertEquals(Engine.GODOT, r.engine)
    }

    @Test fun pckWithWrongHeaderIsNotGodot() {
        val r = EngineDetector.detect(listOf("game.exe", "game.pck")) { "XXXX".toByteArray() }
        assertEquals(Engine.WINDOWS_OTHER, r.engine)
    }

    @Test fun godotByNameWithoutReader() = assertEquals(Engine.GODOT, detect("MyGame.exe", "MyGame.pck"))
}
