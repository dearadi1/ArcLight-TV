package tv.arclight.ui

import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Random

class PairingCodeTest {
    @Test fun difficultPatternsDecodeToTheExactSameLinkAcrossCardSizes() {
        // These synthetic patterns trigger finder or alignment errors with the default mask.
        for ((size, seed) in listOf(96 to 93, 166 to 71, 216 to 68, 248 to 71, 380 to 68)) {
            val random = Random(seed.toLong())
            val url = buildString {
                append("http://192.168.1.8:18968/#")
                repeat(48) { append(random.nextInt(16).toString(16)) }
            }
            val matrix = pairingMatrix(url, size)
            assertEquals(size, matrix.width)
            val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) 0 else 0xFFFFFF }
            val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(size, size, pixels)))
            assertEquals(url, MultiFormatReader().decode(bitmap).text)
        }
    }
}
