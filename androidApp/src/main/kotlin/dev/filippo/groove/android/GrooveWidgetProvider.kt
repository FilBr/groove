package dev.filippo.groove.android

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.widget.RemoteViews
import dev.filippo.groove.NowPlaying
import dev.filippo.groove.ui.loadSessionCover
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** Material You Home Screen Now Playing widget with live artwork and playback controls. */
class GrooveWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val app = context.applicationContext as? GrooveApplication ?: return
        refreshWidgets(context, appWidgetManager, appWidgetIds, app.app.core.nowPlaying.value, lastCoverArt = null, cachedBitmap = null)
        val song = app.app.core.nowPlaying.value.current ?: return
        val coverArt = song.coverArt ?: return
        MainScope().launch {
            val bmp = runCatching { loadSessionCover(context, app.app.core, coverArt, 300) }.getOrNull()
            refreshWidgets(context, appWidgetManager, appWidgetIds, app.app.core.nowPlaying.value, coverArt, bmp)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val app = context.applicationContext as? GrooveApplication ?: return
        val core = app.app.core
        when (intent.action) {
            ACTION_PLAY_PAUSE -> core.toggle()
            ACTION_NEXT -> core.next()
            ACTION_PREV -> core.previous()
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "dev.filippo.groove.widget.PLAY_PAUSE"
        const val ACTION_NEXT = "dev.filippo.groove.widget.NEXT"
        const val ACTION_PREV = "dev.filippo.groove.widget.PREV"

        fun hasActiveWidgets(context: Context): Boolean {
            val mgr = AppWidgetManager.getInstance(context)
            return mgr.getAppWidgetIds(ComponentName(context, GrooveWidgetProvider::class.java)).isNotEmpty()
        }

        fun updateAll(context: Context, now: NowPlaying, coverBitmap: Bitmap?) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, GrooveWidgetProvider::class.java))
            if (ids.isEmpty()) return
            refreshWidgets(context, mgr, ids, now, now.current?.coverArt, coverBitmap)
        }

        private fun refreshWidgets(
            context: Context,
            manager: AppWidgetManager,
            ids: IntArray,
            now: NowPlaying,
            lastCoverArt: String?,
            cachedBitmap: Bitmap?,
        ) {
            val song = now.current
            val rounded = cachedBitmap?.takeIf { lastCoverArt == song?.coverArt }?.let(::roundCorners)
            for (id in ids) {
                val views = RemoteViews(context.packageName, R.layout.widget_groove)
                views.setTextViewText(R.id.widget_title, song?.title ?: "Groove")
                views.setTextViewText(R.id.widget_artist, song?.artist ?: "Tap to open Groove")
                views.setImageViewResource(
                    R.id.widget_play,
                    if (now.playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
                )
                if (rounded != null) {
                    views.setImageViewBitmap(R.id.widget_cover, rounded)
                } else {
                    views.setImageViewResource(R.id.widget_cover, R.drawable.splash_disc)
                }
                val openIntent = PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                views.setOnClickPendingIntent(R.id.widget_root, openIntent)
                views.setOnClickPendingIntent(R.id.widget_cover, openIntent)
                views.setOnClickPendingIntent(R.id.widget_meta, openIntent)
                views.setOnClickPendingIntent(R.id.widget_prev, actionIntent(context, ACTION_PREV, 1))
                views.setOnClickPendingIntent(R.id.widget_play, actionIntent(context, ACTION_PLAY_PAUSE, 2))
                views.setOnClickPendingIntent(R.id.widget_next, actionIntent(context, ACTION_NEXT, 3))
                manager.updateAppWidget(id, views)
            }
        }

        private fun actionIntent(context: Context, action: String, code: Int): PendingIntent {
            val intent = Intent(context, GrooveWidgetProvider::class.java).apply { this.action = action }
            return PendingIntent.getBroadcast(
                context,
                code,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        private fun roundCorners(src: Bitmap): Bitmap {
            val size = minOf(src.width, src.height).coerceAtMost(240)
            val scaled = Bitmap.createScaledBitmap(src, size, size, true)
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val radius = size * 0.18f
            canvas.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), radius, radius, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(scaled, 0f, 0f, paint)
            return out
        }
    }
}
