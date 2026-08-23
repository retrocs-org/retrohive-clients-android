package org.retrocs.retrohive.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Which launcher icon this app wears.
 *
 * Android has no API for swapping an icon, so this is the trick the platform
 * leaves you: four `activity-alias` entries in the manifest, one enabled at a
 * time. Enabling a different one changes what the launcher draws, and disabling
 * the others is what stops four copies of the app appearing at once.
 *
 * The aliases are declared in AndroidManifest.xml; the names here have to match
 * them exactly, which is why they are written out rather than derived. A typo
 * disables every alias and the app vanishes from the launcher until one is
 * enabled again - which is also why [choose] enables the new one before
 * disabling the old.
 */
enum class AppIcon(val alias: String, val label: String) {
    VIVID("org.retrocs.retrohive.ui.IconVivid", "Vivid"),
    LIGHT("org.retrocs.retrohive.ui.IconLight", "Light"),
    DEEP("org.retrocs.retrohive.ui.IconDeep", "Deep"),
    CANDY("org.retrocs.retrohive.ui.IconCandy", "Candy");

    companion object {
        /**
         * Whichever alias is enabled, or Vivid.
         *
         * Vivid is the default in the manifest and the fallback here: an install
         * that has never chosen reports nothing enabled through this API on some
         * launchers, and answering "none" would leave the settings screen with no
         * row selected.
         */
        fun current(context: Context): AppIcon {
            val pm = context.packageManager
            return entries.firstOrNull { icon ->
                pm.getComponentEnabledSetting(ComponentName(context, icon.alias)) ==
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } ?: VIVID
        }

        /**
         * Wear a different one.
         *
         * The new alias is enabled first. Disabling the current one first would
         * leave a moment with no launcher entry at all, and on some launchers
         * that moment is long enough for the app to disappear from the home
         * screen and not come back.
         *
         * DONT_KILL_APP, because the default is to kill the process - which
         * would close the app on the tap that changed its icon.
         */
        fun choose(context: Context, icon: AppIcon) {
            val pm = context.packageManager
            pm.setComponentEnabledSetting(
                ComponentName(context, icon.alias),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
            entries.filter { it != icon }.forEach { other ->
                pm.setComponentEnabledSetting(
                    ComponentName(context, other.alias),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
    }
}
