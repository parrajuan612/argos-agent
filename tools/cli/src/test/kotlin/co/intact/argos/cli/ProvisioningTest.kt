package co.intact.argos.cli

import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.testing.test
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProvisioningTest {
    private val certHex =
        "CC:A7:1B:4F:A8:70:07:0E:D9:E4:42:CA:13:89:AE:BF:00:AE:0F:96:EE:20:BA:3A:06:94:59:9A:36:14:56:2A"

    private fun payload(wifi: ProvisioningWifi? = null): JsonObject =
        provisioningPayload("https://x.example/agent.apk", certHex, "tok-1", "t1", "https://api.example", wifi)

    @Test
    fun checksumEsBase64UrlSinRelleno() {
        val c = signatureChecksum(certHex)
        assertEquals(43, c.length)
        assertFalse(c.contains('=') || c.contains('+') || c.contains('/'))
        assertEquals(c, signatureChecksum(certHex.replace(":", "").lowercase()))
    }

    @Test
    fun checksumInvalidoSeRechaza() {
        assertFailsWith<CliktError> { signatureChecksum("abcd") }
    }

    @Test
    fun payloadLlevaAdminDescargaYExtras() {
        val p = payload()
        assertEquals(
            "co.intact.argos.agent/.AgentAdminReceiver",
            p["android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME"]!!.jsonPrimitive.content,
        )
        val extras = p["android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE"]!!.jsonObject
        assertEquals("tok-1", extras["enrollmentToken"]!!.jsonPrimitive.content)
        assertEquals("https://api.example", extras["apiUrl"]!!.jsonPrimitive.content)
        assertFalse("android.app.extra.PROVISIONING_WIFI_SSID" in p)
    }

    @Test
    fun wifiSeIncluyeSoloSiSeDa() {
        val p = payload(ProvisioningWifi("Estacion", "clave", "WPA"))
        assertEquals("Estacion", p["android.app.extra.PROVISIONING_WIFI_SSID"]!!.jsonPrimitive.content)
        assertEquals("clave", p["android.app.extra.PROVISIONING_WIFI_PASSWORD"]!!.jsonPrimitive.content)
        val open = payload(ProvisioningWifi("Abierta", "", "NONE"))
        assertFalse("android.app.extra.PROVISIONING_WIFI_PASSWORD" in open)
    }

    @Test
    fun httpSoloConAllowHttp() {
        assertFailsWith<CliktError> { provisioningPayload("http://x/a.apk", certHex, "t", "t1", "https://a") }
        provisioningPayload("http://x/a.apk", certHex, "t", "t1", "http://a", allowCleartext = true)
    }

    @Test
    fun elQrGeneradoSeLeeDeVuelta() {
        val out = File.createTempFile("prov", ".png")
        try {
            val result =
                cli().test(
                    "provisioning-qr --tenant t1 --api-url https://api.example --apk-url https://x.example/a.apk " +
                        "--cert-sha256 $certHex --token tok-9 --wifi-ssid Estacion --wifi-password clave --out ${out.absolutePath}",
                )
            assertEquals(0, result.statusCode, result.output)
            val image = ImageIO.read(out)
            val bitmap =
                BinaryBitmap(
                    HybridBinarizer(
                        RGBLuminanceSource(
                            image.width,
                            image.height,
                            image.getRGB(0, 0, image.width, image.height, null, 0, image.width),
                        ),
                    ),
                )
            val text = QRCodeReader().decode(bitmap).text
            assertTrue("tok-9" in text && "Estacion" in text)
        } finally {
            out.delete()
        }
    }
}
