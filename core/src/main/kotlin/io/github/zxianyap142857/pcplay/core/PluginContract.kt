package io.github.zxianyap142857.pcplay.core

/**
 * The contract between the launcher and engine add-ons (separate plugin APKs).
 *
 * An add-on declares an activity like this in its AndroidManifest.xml:
 *
 * ```xml
 * <activity android:name=".RunGameActivity" android:exported="true">
 *   <intent-filter>
 *     <action android:name="io.github.zxianyap142857.pcplay.action.RUN_GAME" />
 *     <category android:name="android.intent.category.DEFAULT" />
 *   </intent-filter>
 *   <meta-data android:name="io.github.zxianyap142857.pcplay.PLUGIN_FAMILY" android:value="kirikiri" />
 *   <meta-data android:name="io.github.zxianyap142857.pcplay.CONTRACT_VERSION" android:value="1" />
 * </activity>
 * ```
 *
 * In release builds the launcher only starts add-ons signed with the same
 * certificate as itself (see the app's PluginRegistry), so another app cannot
 * pose as one. Add-ons should in turn check that the caller is the launcher.
 */
object PluginContract {
    const val CONTRACT_VERSION = 1

    private const val NS = "io.github.zxianyap142857.pcplay"

    const val ACTION_RUN_GAME = "$NS.action.RUN_GAME"

    const val META_PLUGIN_FAMILY = "$NS.PLUGIN_FAMILY"
    const val META_CONTRACT_VERSION = "$NS.CONTRACT_VERSION"

    /** String: the [Engine.id] that was detected. */
    const val EXTRA_ENGINE_ID = "$NS.extra.ENGINE_ID"

    /** String: the launcher's id for the game, used to keep saves apart. */
    const val EXTRA_GAME_ID = "$NS.extra.GAME_ID"

    /** String: display title. */
    const val EXTRA_GAME_TITLE = "$NS.extra.GAME_TITLE"

    /** String: JSON profile (resolution, text speed, Wine settings ...). */
    const val EXTRA_PROFILE_JSON = "$NS.extra.PROFILE_JSON"

    /** Int: [CONTRACT_VERSION] the launcher speaks. */
    const val EXTRA_CONTRACT_VERSION = "$NS.extra.CONTRACT_VERSION"

    // The game folder itself travels as the intent's data URI with read and
    // write URI permission granted to the add-on.
}
