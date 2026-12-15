package s1a

import android.graphics.Bitmap
import android.util.Base64
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter

internal object InvitationQr {
    private const val PREFIX = "OMDEV1:"
    private const val FLAGS = Base64.NO_WRAP or Base64.URL_SAFE
    fun render(data: ByteArray): Bitmap {
        require(data.size == 80)
        val matrix = QRCodeWriter().encode(PREFIX + Base64.encodeToString(data, FLAGS), BarcodeFormat.QR_CODE, 384, 384)
        return Bitmap.createBitmap(IntArray(384 * 384) { if (matrix[it % 384, it / 384]) -16777216 else -1 },
            384, 384, Bitmap.Config.ARGB_8888)
    }

    fun read(image: Bitmap): ByteArray {
        val w = image.width
        val h = image.height
        require(w in 1..1024 && h in 1..1024)
        val pixels = IntArray(w * h)
        image.getPixels(pixels, 0, w, 0, 0, w, h)
        val message = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, pixels)))).text
        require(message.startsWith(PREFIX) && message.length == PREFIX.length + 108)
        return Base64.decode(message.removePrefix(PREFIX), FLAGS).also {
            require(it.size == 80 && PREFIX + Base64.encodeToString(it, FLAGS) == message)
        }
    }
}
