package co.intact.argos.cli

import co.intact.argos.protocol.DevKeys
import co.intact.argos.protocol.EnrollmentTokenRequest
import co.intact.argos.protocol.EnrollmentTokenResponse
import co.intact.argos.protocol.UnlockTokenRequest
import co.intact.argos.protocol.UnlockTokenResponse
import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import com.github.ajalt.clikt.parameters.types.file
import com.github.ajalt.clikt.parameters.types.int
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

internal class Group(
    name: String,
    private val description: String,
) : CliktCommand(name = name) {
    override fun help(context: Context) = description

    override fun run() = Unit
}

fun dev(): CliktCommand = Group("dev", "Herramientas de desarrollo.").subcommands(DevInit())

fun enrollToken(): CliktCommand = Group("enroll-token", "Tokens de enrolamiento (§8).").subcommands(EnrollTokenCreate())

private class EnrollTokenCreate : CliktCommand(name = "create") {
    private val server by serverOption()
    private val tenant by option("--tenant", help = "Cliente al que queda ligado el equipo").required()

    override fun help(context: Context) = "Crea un token de un solo uso, vigente 24 h."

    override fun run() {
        val response =
            adminPost(
                server,
                "/admin/v1/enrollment-tokens",
                EnrollmentTokenRequest.serializer(),
                EnrollmentTokenRequest(tenant),
                EnrollmentTokenResponse.serializer(),
            )
        echo(response.enrollmentToken)
    }
}

fun unlock(): CliktCommand =
    Group("unlock", "Desbloqueo local de una pistola (§6).").subcommands(UnlockQr(), UnlockCode())

private class DevInit : CliktCommand(name = "init") {
    private val dir by option("--dir", help = "Carpeta de las llaves").file().default(DevKeys.defaultDir())
    private val force by option("--force", help = "Reemplaza las llaves existentes").flag()

    override fun help(context: Context) = "Crea la llave de desarrollo del mock-server."

    override fun run() {
        if (!force && DevKeys.load(dir) != null) {
            echo("Ya hay llaves en $dir (usa --force para reemplazarlas).")
            return
        }
        DevKeys.generate().save(dir)
        echo("Llave de desarrollo creada en $dir. No la subas al repositorio.")
    }
}

private abstract class UnlockCommand(
    name: String,
) : CliktCommand(name = name) {
    private val server by serverOption()
    private val device by option("--device", help = "ID del equipo (dev-xxxxxxxx)").required()
    private val challenge by option("--challenge", help = "Reto que muestra la pistola (XXXX-NNNNNN)").required()
    private val minutes by option("--minutes", help = "Duración del modo técnico").int().default(30)

    protected fun grant(): UnlockTokenResponse =
        adminPost(
            server,
            "/admin/v1/devices/$device/unlock-token",
            UnlockTokenRequest.serializer(),
            UnlockTokenRequest(challenge, minutes),
            UnlockTokenResponse.serializer(),
        )
}

private class UnlockQr : UnlockCommand("qr") {
    private val out by option("--out", help = "Archivo PNG del QR").file().default(File("unlock-qr.png"))
    private val tokenOnly by option("--token-only", help = "Imprime solo el texto del token").flag()

    override fun help(context: Context) = "Genera el QR firmado (vale 10 minutos y un solo uso)."

    override fun run() {
        val token = grant().token
        if (tokenOnly) {
            echo(token)
            return
        }
        writeQr(token, out)
        echo("QR guardado en ${out.absolutePath}. Ábrelo en una pantalla y escanéalo con la pistola.")
    }
}

private class UnlockCode : UnlockCommand("code") {
    override fun help(context: Context) = "Código de 8 dígitos para dictar (15 o 30 minutos)."

    override fun run() {
        echo(grant().code ?: throw CliktError("El código numérico solo admite 15 o 30 minutos."))
    }
}

private const val QR_SIZE = 600

internal fun writeQr(
    text: String,
    out: File,
    size: Int = QR_SIZE,
    /** Menos redundancia = módulos más grandes, más fácil de escanear con un texto largo. */
    lowRedundancy: Boolean = false,
) {
    val hints = mutableMapOf<EncodeHintType, Any>(EncodeHintType.MARGIN to 4)
    if (lowRedundancy) hints[EncodeHintType.ERROR_CORRECTION] = ErrorCorrectionLevel.L
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val image = BufferedImage(matrix.width, matrix.height, BufferedImage.TYPE_BYTE_BINARY)
    for (x in 0 until matrix.width) {
        for (y in 0 until matrix.height) {
            image.setRGB(x, y, if (matrix[x, y]) 0x000000 else 0xFFFFFF)
        }
    }
    ImageIO.write(image, "png", out)
}
