package com.vagosolutions.doomwallpaper

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle

/**
 * Home screen AppWidgetProvider displaying a live view of autonomous DOOM AI gameplay.
 */
class DoomLiveWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_TOGGLE_LIVE = "com.vagosolutions.doomwallpaper.ACTION_WIDGET_TOGGLE_LIVE"
        const val ACTION_NEXT_MAP = "com.vagosolutions.doomwallpaper.ACTION_WIDGET_NEXT_MAP"
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        DoomLiveWidgetController.ensureRunning(context, renderImmediately = true)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        DoomLiveWidgetController.ensureRunning(context, renderImmediately = true)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        DoomLiveWidgetController.onOptionsChanged(context)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        DoomLiveWidgetController.onWidgetsDeleted(context, appWidgetIds)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        DoomLiveWidgetController.stopAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_TOGGLE_LIVE -> DoomLiveWidgetController.toggleLive(context)
            ACTION_NEXT_MAP -> DoomLiveWidgetController.advanceMission(context)
        }
    }
}
