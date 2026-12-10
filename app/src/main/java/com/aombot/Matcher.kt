package com.aombot

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Grayscale image shrunk by [factor], with integral images for fast window statistics. */
class Gray(val w: Int, val h: Int, val px: FloatArray) {
    private var sum: DoubleArray? = null
    private var sq: DoubleArray? = null

    fun ensureIntegral() {
        if (sum != null) return
        val s = DoubleArray((w + 1) * (h + 1))
        val q = DoubleArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var rs = 0.0
            var rq = 0.0
            for (x in 0 until w) {
                val v = px[y * w + x].toDouble()
                rs += v; rq += v * v
                val i = (y + 1) * (w + 1) + (x + 1)
                s[i] = s[i - (w + 1)] + rs
                q[i] = q[i - (w + 1)] + rq
            }
        }
        sum = s; sq = q
    }

    /** Returns sum and sum of squares of the window. */
    fun window(x: Int, y: Int, ww: Int, wh: Int, out: DoubleArray) {
        val s = sum!!; val q = sq!!
        val W = w + 1
        val a = y * W + x
        val b = y * W + x + ww
        val c = (y + wh) * W + x
        val d = (y + wh) * W + x + ww
        out[0] = s[d] - s[b] - s[c] + s[a]
        out[1] = q[d] - q[b] - q[c] + q[a]
    }

    companion object {
        fun from(argb: IntArray, W: Int, H: Int, f: Int): Gray {
            val w = W / f
            val h = H / f
            val out = FloatArray(max(0, w * h))
            val inv = 1f / (f * f)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    var acc = 0
                    val y0 = y * f
                    val x0 = x * f
                    for (dy in 0 until f) {
                        val row = (y0 + dy) * W + x0
                        for (dx in 0 until f) {
                            val c = argb[row + dx]
                            acc += (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
                        }
                    }
                    out[y * w + x] = acc * inv
                }
            }
            return Gray(w, h, out)
        }
    }
}

/** A screenshot ready for searching. */
class Frame(bmp: Bitmap) {
    val w = bmp.width
    val h = bmp.height
    val argb = IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
    private val levels = HashMap<Int, Gray>()

    fun gray(f: Int): Gray = levels.getOrPut(f) { Gray.from(argb, w, h, f).also { it.ensureIntegral() } }
}

/** A saved button picture. */
class Template(val name: String, bmp: Bitmap) {
    val w = bmp.width
    val h = bmp.height
    val argb = IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
    val meanR: Float
    val meanG: Float
    val meanB: Float
    private val levels = HashMap<Int, Prepared>()

    class Prepared(val w: Int, val h: Int, val zero: FloatArray, val norm: Double, val mean: Float)

    init {
        var r = 0L; var g = 0L; var b = 0L
        for (c in argb) { r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF }
        val n = max(1, argb.size)
        meanR = r.toFloat() / n; meanG = g.toFloat() / n; meanB = b.toFloat() / n
    }

    fun prepared(f: Int): Prepared = levels.getOrPut(f) {
        val g = Gray.from(argb, w, h, f)
        val n = max(1, g.px.size)
        val mean = g.px.sum() / n
        val zero = FloatArray(g.px.size) { g.px[it] - mean }
        var norm = 0.0
        for (v in zero) norm += (v * v).toDouble()
        Prepared(g.w, g.h, zero, norm, mean)
    }

    companion object {
        private val cache = HashMap<String, Pair<Long, Template>>()

        @Synchronized
        fun load(file: File): Template? {
            if (!file.exists()) return null
            val key = file.absolutePath
            val hit = cache[key]
            if (hit != null && hit.first == file.lastModified()) return hit.second
            val bmp = BitmapFactory.decodeFile(file.path) ?: return null
            val t = Template(file.name.removeSuffix(".png"), bmp)
            bmp.recycle()
            cache[key] = file.lastModified() to t
            return t
        }

        @Synchronized
        fun forget(file: File) { cache.remove(file.absolutePath) }
    }
}

class MatchResult(val found: Boolean, val cx: Int, val cy: Int, val score: Float, val colorDiff: Int)

object Matcher {
    private class Cand(val x: Int, val y: Int, val s: Float)

    /** Finds [t] in [frame]. Coordinates returned are the centre of the match in screen pixels. */
    fun find(frame: Frame, t: Template, threshold: Float, colorTol: Int): MatchResult {
        if (t.w < 4 || t.h < 4 || t.w > frame.w || t.h > frame.h) return MatchResult(false, 0, 0, 0f, 0)

        // Coarse level: shrink as much as possible while the picture stays >= 12 px.
        var f = 1
        while (f * 2 <= 8 && min(t.w, t.h) / (f * 2) >= 12) f *= 2
        val coarse = scan(frame.gray(f), t.prepared(f), null)
        val minCoarse = threshold - 0.25f
        val picks = ArrayList<Cand>()
        val tp = t.prepared(f)
        for (c in coarse.sortedByDescending { it.s }) {
            if (c.s < minCoarse || picks.size >= 5) break
            if (picks.none { abs(it.x - c.x) < max(2, tp.w / 2) && abs(it.y - c.y) < max(2, tp.h / 2) }) picks.add(c)
        }
        if (picks.isEmpty()) {
            val best = coarse.maxByOrNull { it.s }?.s ?: 0f
            return MatchResult(false, 0, 0, best, 0)
        }

        // Fine level: refine around the best candidates.
        val ff = max(1, f / 2)
        val fg = frame.gray(ff)
        val ft = t.prepared(ff)
        val r = f / ff + 1
        var best: Cand? = null
        for (p in picks) {
            val bx = p.x * f / ff
            val by = p.y * f / ff
            val area = intArrayOf(bx - r, by - r, bx + r, by + r)
            for (c in scan(fg, ft, area)) if (best == null || c.s > best.s) best = c
        }
        val b = best ?: return MatchResult(false, 0, 0, 0f, 0)
        val x0 = b.x * ff
        val y0 = b.y * ff
        val diff = colorDiff(frame, t, x0, y0)
        val ok = b.s >= threshold && diff <= colorTol
        return MatchResult(ok, x0 + t.w / 2, y0 + t.h / 2, b.s, diff)
    }

    /** Normalised cross-correlation of template over image (optionally only inside [area] = x0,y0,x1,y1). */
    private fun scan(img: Gray, t: Template.Prepared, area: IntArray?): List<Cand> {
        val out = ArrayList<Cand>()
        val maxX = img.w - t.w
        val maxY = img.h - t.h
        if (maxX < 0 || maxY < 0) return out
        val xa = max(0, area?.get(0) ?: 0)
        val ya = max(0, area?.get(1) ?: 0)
        val xb = min(maxX, area?.get(2) ?: maxX)
        val yb = min(maxY, area?.get(3) ?: maxY)
        val n = (t.w * t.h).toDouble()
        val win = DoubleArray(2)
        val px = img.px
        val tz = t.zero
        val iw = img.w
        val flatTemplate = t.norm < 1e-3
        for (y in ya..yb) {
            for (x in xa..xb) {
                img.window(x, y, t.w, t.h, win)
                val s: Float
                if (flatTemplate) {
                    // Plain-colour picture: compare brightness only.
                    s = (1.0 - abs(win[0] / n - t.mean) / 255.0).toFloat()
                } else {
                    val varI = win[1] - win[0] * win[0] / n
                    if (varI < 1e-3) { out.add(Cand(x, y, 0f)); continue }
                    var cross = 0.0
                    var k = 0
                    for (ty in 0 until t.h) {
                        var idx = (y + ty) * iw + x
                        var acc = 0f
                        for (tx in 0 until t.w) {
                            acc += tz[k] * px[idx]
                            k++; idx++
                        }
                        cross += acc
                    }
                    s = (cross / sqrt(varI * t.norm)).toFloat()
                }
                out.add(Cand(x, y, s))
            }
        }
        return out
    }

    /** Biggest difference (0..255) between the average R, G or B of the picture and the screen area. */
    private fun colorDiff(frame: Frame, t: Template, x0: Int, y0: Int): Int {
        var r = 0L; var g = 0L; var b = 0L; var n = 0
        var y = 0
        while (y < t.h) {
            val fy = y0 + y
            if (fy >= frame.h) break
            var x = 0
            while (x < t.w) {
                val fx = x0 + x
                if (fx < frame.w) {
                    val c = frame.argb[fy * frame.w + fx]
                    r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF; n++
                }
                x += 2
            }
            y += 2
        }
        if (n == 0) return 255
        val dr = abs(r.toFloat() / n - t.meanR)
        val dg = abs(g.toFloat() / n - t.meanG)
        val db = abs(b.toFloat() / n - t.meanB)
        return max(dr, max(dg, db)).toInt()
    }
}
