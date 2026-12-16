package co.intact.argos.cli

import co.intact.argos.protocol.DevKeys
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
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

private class Group(
    name: String,
    private val description: String,
) : CliktCommand(name = name) {
    override fun help(context: Context) = description

    override fun run() = Unit
}

fun dev(): CliktCommand = Group("dev", "Herramientas de desarrollo.").subcommands(DevInit())

fun unlock(): CliktCommand =
    Group("unlock", "Desbloqueo local de una pistola (§6).").subcommands(UnlockQr(), UnlockCode())

private class DevInit : CliktCommand(name = "init") {
    private val dir by option("--dir", help = "Carpeta de las llaves").file().default(DevKeys.defaultDir())
    private val force by option("--force", help = "Reemplaza las llaves existentes").flag()

    override fun help(context: Context) = "Crea las llaves de desarrollo. Después hay que recompilar el agente debug."

    override fun run() {
        if (!force && DevKeys.load(dir) != null) {
            echo("Ya hay llaves en $dir (usa --force para reemplazarlas).")
            return
        }
        DevKeys.generate().save(dir)
        echo("Llaves de desarrollo creadas en $dir. No las subas al repositorio.")
    }
}

private abstract class UnlockCommand(
    name: String,
) : CliktCommand(name = name) {
    private val device by option("--device", help = "ID del equipo (dev-xxxxxxxx)").required()
    private val challenge by option("--challenge", help = "Reto que muestra la pistola (XXXX-NNNNNN)").required()
    private val minutes by option("--minutes", help = "Duración del modo técnico").int().default(30)
    private val dir by option("--dir", help = "Carpeta de las llaves").file().default(DevKeys.defaultDir())

    protected fun grant(): DevKeys.Grant {
        val keys = DevKeys.load(dir) ?: throw CliktError("No hay llaves en $dir: corre `argos-cli dev init`.")
        return keys.grant(device, challenge, minutes, System.currentTimeMillis() / 1000)
            ?: throw CliktError("El reto no es de $device o la duración no está entre 1 y 30 minutos.")
    }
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
) {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, QR_SIZE, QR_SIZE, mapOf(EncodeHintType.MARGIN to 4))
    val image = BufferedImage(matrix.width, matrix.height, BufferedImage.TYPE_BYTE_BINARY)
    for (x in 0 until matrix.width) {
        for (y in 0 until matrix.height) {
            image.setRGB(x, y, if (matrix[x, y]) 0x000000 else 0xFFFFFF)
        }
    }
    ImageIO.write(image, "png", out)
}
