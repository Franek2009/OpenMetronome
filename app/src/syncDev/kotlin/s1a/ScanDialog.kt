@file:Suppress("DEPRECATION")
package s1a

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.Camera
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** RAM-only preview, no external capture intent, image files or persistent grants. */
internal object ScanDialog {
    fun open(activity: Activity, preview: () -> Unit, accept: (Bitmap) -> Unit): AlertDialog {
        val surface = SurfaceView(activity)
        val dialog = AlertDialog.Builder(activity).setTitle("Zeskanuj QR drugiego urządzenia")
            .setView(surface).setNegativeButton("Anuluj", null).create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val worker = Executors.newSingleThreadExecutor()
        val decoding = AtomicBoolean()
        var camera: Camera? = null
        fun stop() {
            camera?.release()
            camera = null
            worker.shutdownNow()
        }
        dialog.setOnDismissListener { stop() }
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceDestroyed(holder: SurfaceHolder) = stop()
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) = Unit
            override fun surfaceCreated(holder: SurfaceHolder) {
                try {
                    val device = Camera.open()
                    camera = device
                    val params = device.parameters
                    val size = params.supportedPreviewSizes.filter { it.width <= 1024 && it.height <= 1024 }
                        .maxBy { it.width * it.height }
                    params.setPreviewSize(size.width, size.height)
                    params.previewFormat = ImageFormat.NV21
                    device.parameters = params
                    device.setPreviewDisplay(holder)
                    device.setDisplayOrientation(90)
                    device.setPreviewCallback { frame, _ ->
                        if (worker.isShutdown || frame == null || !decoding.compareAndSet(false, true))
                            return@setPreviewCallback
                        preview()
                        val y = frame.copyOf(size.width * size.height)
                        worker.execute {
                            val pixels = IntArray(y.size) { -16777216 or ((y[it].toInt() and 255) * 65793) }
                            val image = Bitmap.createBitmap(pixels, size.width, size.height, Bitmap.Config.ARGB_8888)
                            val valid = runCatching { InvitationQr.read(image).fill(0) }.isSuccess
                            activity.runOnUiThread {
                                if (valid && dialog.isShowing && camera === device) {
                                    dialog.dismiss()
                                    accept(image)
                                }
                                image.recycle()
                                decoding.set(false)
                            }
                        }
                    }
                    device.startPreview()
                } catch (_: Exception) {
                    stop()
                    dialog.setTitle("Aparat niedostępny. Użyj kodu.")
                }
            }
        })
        dialog.show()
        return dialog
    }
}
