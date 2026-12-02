package com.mina.sammyplayer.ui

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.mina.sammyplayer.R

/**
 * The three launcher icons. Each one is an activity-alias of MainActivity with its own icon and TV banner
 * (see AndroidManifest.xml); exactly one alias is enabled at a time, and that is what the TV home screen shows.
 */
object AppIcons {
    class Style(val alias: String, val label: String, val preview: Int, val onByDefault: Boolean)

    val all = listOf(
        Style("com.mina.sammyplayer.LauncherWarm", "寫實暖光", R.drawable.icon_warm, true),
        Style("com.mina.sammyplayer.LauncherWatercolor", "水彩手繪", R.drawable.icon_watercolor, false),
        Style("com.mina.sammyplayer.LauncherPop", "普普藝術", R.drawable.icon_pop, false),
    )

    private fun component(ctx: Context, s: Style) = ComponentName(ctx.packageName, s.alias)

    private fun isOn(ctx: Context, s: Style) = when (ctx.packageManager.getComponentEnabledSetting(component(ctx, s))) {
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> s.onByDefault
        else -> false
    }

    fun current(ctx: Context): Style = all.firstOrNull { isOn(ctx, it) } ?: all[0]

    /** Turns the chosen entry on before the others off, so the launcher never sees the app without an entry. */
    fun use(ctx: Context, s: Style) {
        val pm = ctx.packageManager
        pm.setComponentEnabledSetting(component(ctx, s), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        for (o in all) if (o !== s)
            pm.setComponentEnabledSetting(component(ctx, o), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        refreshLauncher(ctx)
    }

    /**
     * TV launchers keep showing the old banner until they restart (seen on the stock Android TV launcher).
     * While we are in front the launcher sits in the background, so ending its process makes HOME start it
     * fresh with the new icon. Where that is not allowed (Android 14+, or a protected launcher) nothing
     * happens and the new icon shows after the next restart of the box.
     */
    private fun refreshLauncher(ctx: Context) {
        val home = ctx.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName ?: return
        if (home == "android" || home == ctx.packageName) return  // "android": no default launcher chosen
        runCatching { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).killBackgroundProcesses(home) }
    }
}
