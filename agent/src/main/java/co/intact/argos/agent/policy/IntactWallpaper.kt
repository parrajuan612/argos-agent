package co.intact.argos.agent.policy

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Log
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import co.intact.argos.agent.R
import java.io.IOException

/** Fondo de pantalla con marca Intact (§17): logo blanco sobre la tinta, en inicio y bloqueo. */
object IntactWallpaper {
    private const val PREFS = "agent_wallpaper"
    private const val KEY_ID = "wallpaper_id"
    private const val LOGO_WIDTH_FRACTION = 0.6f

    /** Solo lo cambia si el actual no es el que puso el agente (p. ej. lo cambiaron en mantenimiento). */
    fun apply(context: Context) {
        val wallpapers = context.getSystemService(WallpaperManager::class.java)
        val prefs =
            context.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_ID, -1) == wallpapers.getWallpaperId(WallpaperManager.FLAG_SYSTEM)) return
        try {
            val id =
                wallpapers.setBitmap(
                    render(context),
                    null,
                    false,
                    WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK,
                )
            prefs.edit { putInt(KEY_ID, id) }
        } catch (e: IOException) {
            Log.w("ArgosPolicy", "No se pudo fijar el fondo de pantalla", e)
        }
    }

    private fun render(context: Context): Bitmap {
        val metrics = context.resources.displayMetrics
        val bitmap = createBitmap(metrics.widthPixels, metrics.heightPixels)
        val canvas = Canvas(bitmap)
        canvas.drawColor(context.getColor(R.color.intact_ink))
        val logo = checkNotNull(context.getDrawable(R.drawable.ic_intact_logo)).mutate()
        logo.setTint(context.getColor(R.color.intact_paper))
        val width = (bitmap.width * LOGO_WIDTH_FRACTION).toInt()
        val height = width * logo.intrinsicHeight / logo.intrinsicWidth
        val left = (bitmap.width - width) / 2
        val top = (bitmap.height - height) / 2
        logo.setBounds(left, top, left + width, top + height)
        logo.draw(canvas)
        return bitmap
    }
}
