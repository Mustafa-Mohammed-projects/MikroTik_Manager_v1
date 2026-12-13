package com.mikrotik.manager.print

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.mikrotik.manager.core.Fmt
import com.mikrotik.manager.core.isArabicNow
import com.mikrotik.manager.domain.model.CardTemplate
import com.mikrotik.manager.domain.model.Voucher
import com.mikrotik.manager.domain.model.VoucherBatch
import com.mikrotik.manager.domain.model.VoucherMode
import java.io.File
import java.net.URLEncoder

/**
 * Draws one voucher card on any Canvas (PDF page, preview bitmap, thermal raster).
 *
 * Arabic text: Canvas.drawText runs Android's text shaper (HarfBuzz), so letters are joined and
 * bidi is resolved correctly with the system Arabic fonts. Text is shrunk to fit its box
 * ([drawFit]) so long Arabic network names never overflow.
 */
class CardRenderer(private val context: Context) {

    private val logoCache = HashMap<String, Bitmap?>()

    private fun logo(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        return logoCache.getOrPut(path) {
            try {
                val f = File(path)
                if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
            } catch (_: Exception) { null }
        }
    }

    fun loginUrl(v: Voucher, t: CardTemplate): String {
        val host = t.loginHost.trim().ifBlank { "192.168.88.1" }
        val u = URLEncoder.encode(v.username, "UTF-8")
        val p = URLEncoder.encode(v.password, "UTF-8")
        return "http://$host/login?username=$u&password=$p"
    }

    /** Renders a single card to a bitmap (preview and thermal printing). */
    fun renderBitmap(v: Voucher, batch: VoucherBatch, t: CardTemplate, widthPx: Int): Bitmap {
        val heightPx = (widthPx * 0.62f).toInt()
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        drawCard(c, RectF(2f, 2f, widthPx - 2f, heightPx - 2f), v, batch, t)
        return bmp
    }

    fun drawCard(c: Canvas, r: RectF, v: Voucher, batch: VoucherBatch, t: CardTemplate) {
        val w = r.width()
        val h = r.height()
        val accent = t.accent.toInt()
        val radius = h * 0.07f
        val ar = isArabicNow()

        // frame
        val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = accent; strokeWidth = maxOf(1f, h * 0.012f)
        }
        c.drawRoundRect(r, radius, radius, frame)

        // header band
        val headerH = h * 0.22f
        val band = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = accent }
        c.save()
        c.clipRect(r.left, r.top, r.right, r.top + headerH)
        c.drawRoundRect(r, radius, radius, band)
        c.restore()

        var textLeft = r.left + w * 0.04f
        val logoBmp = logo(t.logoPath)
        if (logoBmp != null) {
            val side = headerH * 0.8f
            val dst = RectF(r.left + w * 0.03f, r.top + (headerH - side) / 2, r.left + w * 0.03f + side, r.top + (headerH + side) / 2)
            c.drawBitmap(logoBmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
            textLeft = dst.right + w * 0.02f
        }
        val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
        }
        val titleText = t.networkName.ifBlank { "WiFi" }
        drawFit(c, titleText, title, (textLeft + r.right - w * 0.03f) / 2f, r.top + headerH * 0.68f,
            r.right - w * 0.03f - textLeft, headerH * 0.52f)

        // layout of the body
        val qrSide = if (t.showQr) minOf(h * 0.52f, w * 0.34f) else 0f
        val bodyRight = r.right - w * 0.04f - (if (t.showQr) qrSide + w * 0.03f else 0f)
        val bodyLeft = r.left + w * 0.04f
        val bodyW = bodyRight - bodyLeft
        val cx = (bodyLeft + bodyRight) / 2f
        val bodyTop = r.top + headerH

        val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY; textAlign = Paint.Align.CENTER
        }
        val code = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }

        if (batch.mode == VoucherMode.PIN_ONLY) {
            drawFit(c, if (ar) "رقم الكرت" else "Card code", label, cx, bodyTop + h * 0.12f, bodyW, h * 0.075f)
            drawFit(c, v.username, code, cx, bodyTop + h * 0.31f, bodyW, h * 0.17f)
        } else {
            drawFit(c, if (ar) "المستخدم" else "User", label, cx, bodyTop + h * 0.095f, bodyW, h * 0.07f)
            drawFit(c, v.username, code, cx, bodyTop + h * 0.215f, bodyW, h * 0.115f)
            drawFit(c, if (ar) "كلمة المرور" else "Password", label, cx, bodyTop + h * 0.31f, bodyW, h * 0.07f)
            drawFit(c, v.password, code, cx, bodyTop + h * 0.43f, bodyW, h * 0.115f)
        }

        // profile / limits / price line
        val info = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
        }
        val parts = ArrayList<String>()
        parts += batch.profile
        if (batch.limitUptime.isNotBlank()) parts += batch.limitUptime
        if (batch.limitBytes > 0) parts += Fmt.gb(batch.limitBytes)
        if (t.showPrice && batch.price > 0) parts += Fmt.money(batch.price)
        drawFit(c, parts.joinToString("  |  "), info, cx, r.bottom - h * (if (t.supportPhone.isBlank()) 0.07f else 0.17f), bodyW, h * 0.085f)

        if (t.supportPhone.isNotBlank()) {
            val sup = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.DKGRAY; textAlign = Paint.Align.CENTER }
            drawFit(c, (if (ar) "الدعم: " else "Support: ") + t.supportPhone, sup, cx, r.bottom - h * 0.06f, bodyW, h * 0.07f)
        }

        // QR
        if (t.showQr) {
            val qr = RectF(
                r.right - w * 0.04f - qrSide, bodyTop + (r.bottom - bodyTop - qrSide) / 2f,
                r.right - w * 0.04f, bodyTop + (r.bottom - bodyTop - qrSide) / 2f + qrSide
            )
            drawQr(c, loginUrl(v, t), qr)
        }
    }

    private fun drawQr(c: Canvas, text: String, r: RectF) {
        val hints = mapOf<EncodeHintType, Any>(
            EncodeHintType.MARGIN to 0,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
        val pad = r.width() * 0.05f
        val white = Paint().apply { color = Color.WHITE; style = Paint.Style.FILL }
        c.drawRect(r, white)
        val inner = RectF(r.left + pad, r.top + pad, r.right - pad, r.bottom - pad)
        val cell = inner.width() / m.width
        val black = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL; isAntiAlias = false }
        for (y in 0 until m.height) {
            for (x in 0 until m.width) {
                if (m.get(x, y)) {
                    c.drawRect(
                        inner.left + x * cell, inner.top + y * cell,
                        inner.left + (x + 1) * cell + 0.4f, inner.top + (y + 1) * cell + 0.4f, black
                    )
                }
            }
        }
    }

    /** Draws text with its size chosen to fit [maxW] x [maxH]; baseline at [baseY]. */
    private fun drawFit(c: Canvas, text: String, p: TextPaint, cx: Float, baseY: Float, maxW: Float, maxH: Float) {
        if (text.isEmpty() || maxW <= 0f) return
        var size = maxH
        p.textSize = size
        val width = p.measureText(text)
        if (width > maxW) {
            size *= maxW / width
            p.textSize = size
        }
        if (size < 4f) {
            val e = TextUtils.ellipsize(text, p, maxW, TextUtils.TruncateAt.END).toString()
            c.drawText(e, cx, baseY, p)
        } else {
            c.drawText(text, cx, baseY, p)
        }
    }
}
