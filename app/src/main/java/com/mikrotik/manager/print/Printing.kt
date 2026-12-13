package com.mikrotik.manager.print

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import com.mikrotik.manager.domain.model.CardTemplate
import com.mikrotik.manager.domain.model.Voucher
import com.mikrotik.manager.domain.model.VoucherBatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/** A4 sheet with a configurable columns x rows grid of cards (vector text + vector QR). */
class VoucherPdfGenerator(private val renderer: CardRenderer) {

    fun generate(file: File, vouchers: List<Voucher>, batch: VoucherBatch, t: CardTemplate) {
        require(vouchers.isNotEmpty()) { "No vouchers" }
        val pageW = 595          // A4 @ 72 dpi (points)
        val pageH = 842
        val margin = 24f
        val gap = 8f
        val cols = t.columns.coerceIn(1, 5)
        val rows = t.rows.coerceIn(1, 12)
        val cw = (pageW - 2 * margin - (cols - 1) * gap) / cols
        val ch = (pageH - 2 * margin - (rows - 1) * gap) / rows

        val doc = PdfDocument()
        try {
            vouchers.chunked(cols * rows).forEachIndexed { pageIndex, chunk ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageIndex + 1).create())
                chunk.forEachIndexed { i, v ->
                    val col = i % cols
                    val row = i / cols
                    val left = margin + col * (cw + gap)
                    val top = margin + row * (ch + gap)
                    renderer.drawCard(page.canvas, RectF(left, top, left + cw, top + ch), v, batch, t)
                }
                doc.finishPage(page)
            }
            FileOutputStream(file).use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }
}

/**
 * ESC/POS thermal printing (58 mm = 384 dots, 80 mm = 576 dots).
 * Cards are rendered to a bitmap and sent as a raster image (GS v 0), which is the only
 * reliable way to print Arabic on printers without an Arabic code page.
 */
class ThermalPrinter(private val context: Context, private val renderer: CardRenderer) {

    fun buildEscPos(vouchers: List<Voucher>, batch: VoucherBatch, t: CardTemplate, paperMm: Int): ByteArray {
        val width = if (paperMm >= 80) 576 else 384
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x1B, 0x40))                               // ESC @ init
        for (v in vouchers) {
            val bmp = renderer.renderBitmap(v, batch, t.copy(showQr = t.showQr), width)
            writeRaster(out, bmp)
            bmp.recycle()
            out.write(byteArrayOf(0x1B, 0x64, 0x03))                      // ESC d 3 : feed 3 lines
        }
        out.write(byteArrayOf(0x1D, 0x56, 0x42, 0x00))                   // GS V B 0 : partial cut (ignored if none)
        return out.toByteArray()
    }

    private fun writeRaster(out: ByteArrayOutputStream, bmp: Bitmap) {
        val w = bmp.width
        val h = bmp.height
        val bytesPerRow = (w + 7) / 8
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val strip = 128
        var y0 = 0
        while (y0 < h) {
            val rows = minOf(strip, h - y0)
            out.write(byteArrayOf(0x1D, 0x76, 0x30, 0x00))               // GS v 0 m=0
            out.write(bytesPerRow and 0xFF); out.write(bytesPerRow shr 8)
            out.write(rows and 0xFF); out.write(rows shr 8)
            for (y in y0 until y0 + rows) {
                for (bx in 0 until bytesPerRow) {
                    var b = 0
                    for (bit in 0 until 8) {
                        val x = bx * 8 + bit
                        if (x < w) {
                            val p = pixels[y * w + x]
                            val r = (p shr 16) and 0xFF
                            val g = (p shr 8) and 0xFF
                            val bl = p and 0xFF
                            val lum = (r * 299 + g * 587 + bl * 114) / 1000
                            if (lum < 140) b = b or (0x80 shr bit)
                        }
                    }
                    out.write(b)
                }
            }
            y0 += rows
        }
    }

    fun adapter(): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    @SuppressLint("MissingPermission")
    fun bondedDevices(): List<BluetoothDevice> =
        try { adapter()?.bondedDevices?.toList() ?: emptyList() } catch (_: SecurityException) { emptyList() }

    @SuppressLint("MissingPermission")
    suspend fun send(address: String, data: ByteArray) = withContext(Dispatchers.IO) {
        val ad = adapter() ?: throw IllegalStateException("Bluetooth not available")
        val device = ad.getRemoteDevice(address)
        val socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
        try {
            ad.cancelDiscovery()
            socket.connect()
            val os = socket.outputStream
            var off = 0
            while (off < data.size) {
                val n = minOf(512, data.size - off)
                os.write(data, off, n)
                os.flush()
                off += n
                Thread.sleep(25)    // do not overrun cheap printers' buffers
            }
            Thread.sleep(500)
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}

object ShareUtil {
    fun exportsDir(context: Context): File =
        File(context.cacheDir, "exports").apply { mkdirs() }

    fun backupsDir(context: Context): File =
        File(context.filesDir, "backups").apply { mkdirs() }

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    fun share(context: Context, file: File, mime: String, title: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uriFor(context, file))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }
}
