package co.intact.argos.agent.unlock

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import co.intact.argos.agent.R
import co.intact.argos.agent.agentApp
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory

/** Reto de §6.2: muestra el código para dictar a Intact y recibe el QR firmado o el código de 8 dígitos. */
class ChallengeActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var scanner: BarcodeView
    private var lastScanned: String? = null

    private val refresh =
        object : Runnable {
            override fun run() {
                render()
                handler.postDelayed(this, 1_000)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_challenge)
        scanner = findViewById(R.id.scanner)
        scanner.decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
        scanner.decodeContinuous(
            BarcodeCallback { scan ->
                // La cámara repite el mismo QR varias veces por segundo: se procesa una sola vez.
                val text = scan.text ?: return@BarcodeCallback
                if (text == lastScanned) return@BarcodeCallback
                lastScanned = text
                handle(agentApp.unlockVerifier.submitQr(text))
            },
        )
        findViewById<Button>(R.id.submit).setOnClickListener {
            val input = findViewById<EditText>(R.id.code)
            handle(agentApp.unlockVerifier.submitCode(input.text.toString()))
            input.text.clear()
        }
        findViewById<View>(R.id.cancel).setOnClickListener { finish() }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        scanner.resume()
        refresh.run()
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        scanner.pause()
        super.onPause()
    }

    private fun render() {
        val remaining = agentApp.unlockVerifier.lockoutRemainingMillis()
        val waiting = remaining > 0
        findViewById<TextView>(R.id.challenge).text =
            if (waiting) getString(R.string.challenge_blocked) else agentApp.unlockVerifier.challengeText()
        findViewById<TextView>(R.id.device).text = getString(R.string.device_id, agentApp.deviceId)
        findViewById<Button>(R.id.submit).isEnabled = !waiting
        if (waiting) {
            val seconds = remaining / 1000
            status(getString(R.string.challenge_wait, seconds / 60, seconds % 60))
        }
    }

    private fun handle(result: UnlockResult) {
        when {
            result is UnlockResult.Accepted && agentApp.enterMaintenance(result) -> finish()
            result is UnlockResult.Accepted -> status(getString(R.string.challenge_not_allowed))
            result is UnlockResult.Rejected -> status(getString(R.string.challenge_rejected, result.reason))
        }
        render()
    }

    private fun status(text: String) {
        findViewById<TextView>(R.id.status).text = text
    }
}
