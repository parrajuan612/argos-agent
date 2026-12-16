package co.intact.argos.agent.kiosk

import android.os.SystemClock
import android.view.View

private const val TAPS = 7
private const val WINDOW_MILLIS = 4_000L

/** Gesto oculto de §6.2: 7 toques seguidos sobre el logo. */
fun View.setOnSecretTaps(action: () -> Unit) {
    var count = 0
    var first = 0L
    setOnClickListener {
        val now = SystemClock.elapsedRealtime()
        if (count == 0 || now - first > WINDOW_MILLIS) {
            count = 0
            first = now
        }
        if (++count == TAPS) {
            count = 0
            action()
        }
    }
}
