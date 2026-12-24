package tv.arclight.ui

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.ReaderException
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.Decoder
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.detector.Detector
import com.google.zxing.qrcode.encoder.QRCode

/** Some valid encodings contain patterns that a scanner mistakes for alignment marks.
 * Verify the rendered grid off the UI thread. Vary only the QR mask, never the ticket. */
internal fun pairingMatrix(url: String, pixels: Int): BitMatrix {
    val writer = QRCodeWriter()
    // Keep at least two pixels per module on smaller screens, including the quiet zone.
    val level = if (pixels < 106) ErrorCorrectionLevel.M else ErrorCorrectionLevel.Q
    val hints = mutableMapOf<EncodeHintType, Any>(EncodeHintType.ERROR_CORRECTION to level)
    fun encode() = writer.encode(url, BarcodeFormat.QR_CODE, pixels, pixels, hints)
    fun readable(matrix: BitMatrix) = try {
        Decoder().decode(Detector(matrix).detect().bits).text == url
    } catch (_: ReaderException) { false }

    val preferred = encode()
    if (readable(preferred)) return preferred
    for (mask in 0 until QRCode.NUM_MASK_PATTERNS) {
        hints[EncodeHintType.QR_MASK_PATTERN] = mask
        val alternative = encode()
        if (readable(alternative)) return alternative
    }
    return preferred
}
