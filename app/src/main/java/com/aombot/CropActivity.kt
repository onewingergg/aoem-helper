package com.aombot

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min

/** Shows a screenshot; the user drags a box around a button and saves it as a picture. */
class CropActivity : Activity() {

    companion object { const val EXTRA_PATH = "path" }

    private lateinit var src: Bitmap
    private lateinit var cropView: CropView
    private lateinit var panel: LinearLayout
    private lateinit var nameEdit: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra(EXTRA_PATH)
        val bmp = path?.let { BitmapFactory.decodeFile(it) }
        if (bmp == null) { finish(); return }
        src = bmp
        requestedOrientation = if (bmp.width > bmp.height)
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT

        val root = FrameLayout(this)
        cropView = CropView(this, bmp)
        root.addView(cropView, FrameLayout.LayoutParams(-1, -1))

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.argb(210, 25, 25, 25))
            setPadding(12, 6, 12, 6)
        }
        val hintTxt = TextView(this).apply {
            text = "Drag a box around the button"
            setTextColor(Color.WHITE); textSize = 12f
            setPadding(8, 0, 16, 0)
        }
        nameEdit = EditText(this).apply {
            hint = "picture name"
            setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            textSize = 14f; minEms = 7; isSingleLine = true
        }
        val pick = Button(this).apply { text = "Names"; setOnClickListener { pickName() } }
        val move = Button(this).apply { text = "⇅"; setOnClickListener { movePanel() } }
        val saveBtn = Button(this).apply { text = "Save"; setOnClickListener { saveCrop() } }
        val cancel = Button(this).apply { text = "Cancel"; setOnClickListener { finish() } }
        panel.addView(hintTxt); panel.addView(nameEdit); panel.addView(pick)
        panel.addView(move); panel.addView(saveBtn); panel.addView(cancel)
        root.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
    }

    private fun movePanel() {
        val lp = panel.layoutParams as FrameLayout.LayoutParams
        lp.gravity = if (lp.gravity == Gravity.BOTTOM) Gravity.TOP else Gravity.BOTTOM
        panel.layoutParams = lp
    }

    private fun pickName() {
        val cfg = Store.load(this)
        val have = Store.templateNames(this).toSet()
        val used = cfg.usedTemplates()
        val names = (used + listOf("close_x")).distinct()
        val labels = names.map { if (it in have) "$it  (already saved – replace)" else "$it  ← needed" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Which button is this?")
            .setItems(labels) { _, i -> nameEdit.setText(names[i]) }
            .show()
    }

    private fun saveCrop() {
        val name = Store.cleanName(nameEdit.text.toString())
        if (name.isEmpty()) { toast("Type a name or tap Names"); return }
        val r = cropView.selection()
        if (r == null) { toast("Drag a box around the button first"); return }
        val l = r.left.toInt().coerceIn(0, src.width - 1)
        val t = r.top.toInt().coerceIn(0, src.height - 1)
        val w = r.width().toInt().coerceAtMost(src.width - l)
        val h = r.height().toInt().coerceAtMost(src.height - t)
        if (w < 12 || h < 12) { toast("Box is too small – make it bigger"); return }
        val piece = Bitmap.createBitmap(src, l, t, w, h)
        val f = Store.templateFile(this, name)
        FileOutputStream(f).use { piece.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Template.forget(f)
        BotLog.add("Saved picture \"$name\" (${w}x$h)")
        toast("Saved \"$name\"")
        finish()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    /** Displays the bitmap fit-to-screen and lets the user drag a selection box. */
    @SuppressLint("ViewConstructor")
    private class CropView(ctx: Context, val bmp: Bitmap) : View(ctx) {
        private val m = Matrix()
        private val inv = Matrix()
        private var start: FloatArray? = null
        private var end: FloatArray? = null
        private val box = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 4f; color = Color.YELLOW }
        private val shade = Paint().apply { color = Color.argb(110, 0, 0, 0) }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            m.setRectToRect(RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()),
                RectF(0f, 0f, w.toFloat(), h.toFloat()), Matrix.ScaleToFit.CENTER)
            m.invert(inv)
        }

        override fun onDraw(c: Canvas) {
            c.drawColor(Color.BLACK)
            c.drawBitmap(bmp, m, null)
            val s = start; val e = end
            if (s != null && e != null) {
                val r = RectF(min(s[0], e[0]), min(s[1], e[1]), max(s[0], e[0]), max(s[1], e[1]))
                c.drawRect(0f, 0f, width.toFloat(), r.top, shade)
                c.drawRect(0f, r.bottom, width.toFloat(), height.toFloat(), shade)
                c.drawRect(0f, r.top, r.left, r.bottom, shade)
                c.drawRect(r.right, r.top, width.toFloat(), r.bottom, shade)
                c.drawRect(r, box)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { start = floatArrayOf(e.x, e.y); end = floatArrayOf(e.x, e.y) }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> end = floatArrayOf(e.x, e.y)
            }
            invalidate()
            return true
        }

        /** Selection in bitmap pixels. */
        fun selection(): RectF? {
            val s = start ?: return null
            val e = end ?: return null
            val r = RectF(min(s[0], e[0]), min(s[1], e[1]), max(s[0], e[0]), max(s[1], e[1]))
            inv.mapRect(r)
            return r
        }
    }
}
