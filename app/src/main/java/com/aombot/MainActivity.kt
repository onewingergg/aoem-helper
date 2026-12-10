package com.aombot

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val REQ_CAPTURE = 41
    private lateinit var root: LinearLayout
    private lateinit var cfg: Config

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this)
        scroll.fitsSystemWindows = true
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(48))
        }
        scroll.addView(root)
        setContentView(scroll)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ---------- small UI helpers ----------

    private fun heading(s: String) = TextView(this).apply {
        text = s; textSize = 20f; setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.rgb(30, 30, 30)); setPadding(0, dp(18), 0, dp(6))
    }

    private fun text(s: String, size: Float = 14f, color: Int = Color.rgb(60, 60, 60)) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); setPadding(0, dp(2), 0, dp(2))
    }

    private fun btn(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; setOnClickListener { onClick() }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        views.forEach { addView(it) }
    }

    private fun weighted(v: View) = v.apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.rgb(242, 244, 247))
        setPadding(dp(12), dp(10), dp(12), dp(10))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun save() = Store.save(this, cfg)

    // ---------- screen ----------

    private fun render() {
        cfg = Store.load(this)
        root.removeAllViews()
        root.addView(TextView(this).apply {
            text = "AoEM Helper"; textSize = 26f; setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.rgb(20, 60, 120))
        })
        root.addView(text("Auto building, training and gathering for Age of Empires Mobile. " +
            "Using bots breaks the game's rules and can get your account banned – use at your own risk.",
            12f, Color.rgb(160, 60, 40)))

        renderSetup()
        renderHowTo()
        renderPictures()
        renderTasks()
        renderSettings()
        renderLog()
    }

    private fun renderSetup() {
        root.addView(heading("1. Setup"))
        val acc = TapService.instance != null
        val overlay = Settings.canDrawOverlays(this)
        val capturing = BotService.isCapturing

        root.addView(row(
            weighted(text(if (acc) "✅ Accessibility (tapping) is on" else "❌ Accessibility (tapping) is off")),
            btn(if (acc) "Open" else "Turn on") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        ))
        if (!acc) root.addView(text("In Accessibility, open “Installed apps / Downloaded apps” → AoEM Helper → turn on. " +
            "If it is greyed out (Android 13+): open Android Settings → Apps → AoEM Helper → ⋮ menu → " +
            "“Allow restricted settings”, then try again.", 12f))

        root.addView(row(
            weighted(text(if (overlay) "✅ Floating bar allowed" else "❌ Floating bar not allowed")),
            btn(if (overlay) "Open" else "Allow") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        ))

        root.addView(row(
            weighted(text(if (capturing) "✅ Screen reading is running" else "❌ Screen reading is off")),
            btn(if (capturing) "Stop" else "Start") {
                if (capturing) {
                    stopService(Intent(this, BotService::class.java))
                    root.postDelayed({ render() }, 400)
                } else startCapture()
            }
        ))
        if (!capturing) root.addView(text("When Android asks, choose “Entire screen” (not a single app).", 12f))
    }

    private fun startCapture() {
        if (!Settings.canDrawOverlays(this)) { toast("Allow the floating bar first"); return }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) { toast("Screen reading was not allowed"); return }
        val i = Intent(this, BotService::class.java)
            .putExtra(BotService.EXTRA_CODE, resultCode)
            .putExtra(BotService.EXTRA_DATA, data)
        startForegroundService(i)
        toast("Ready – open the game and use the floating bar")
        root.postDelayed({ render() }, 600)
    }

    private fun renderHowTo() {
        root.addView(heading("2. How to use"))
        root.addView(text(
            "• Open Age of Empires Mobile. You'll see a floating bar: ≡ drag · ▶ start/stop · 📷 save a button picture · ✕ close.\n" +
            "• Teach the bot each button once: go to the screen where the button shows, tap 📷, drag a box tightly around the button, " +
            "tap Names and pick which button it is, then Save.\n" +
            "• Capture every picture marked “needed” below. Capture “close_x” too – the bot uses it to close windows when something goes wrong.\n" +
            "• Then press ▶ inside the game. Each task runs again after its interval. Check the Log below to tune it.\n" +
            "• Tip: capture buttons only when they're in their active (coloured) state, so the bot skips greyed-out ones.",
            13f))
    }

    private fun renderPictures() {
        root.addView(heading("3. Button pictures"))
        val have = Store.templateNames(this)
        val missing = cfg.usedTemplates().filter { it !in have }
        if (missing.isNotEmpty()) {
            root.addView(text("Needed: " + missing.joinToString(", "), 13f, Color.rgb(190, 40, 40)))
        } else {
            root.addView(text("All pictures used by your tasks are saved ✅", 13f, Color.rgb(30, 130, 60)))
        }
        if (have.isEmpty()) root.addView(text("No pictures yet. Use 📷 on the floating bar inside the game.", 13f))
        for (name in have) {
            val f = Store.templateFile(this, name)
            val img = ImageView(this).apply {
                val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
                setImageBitmap(BitmapFactory.decodeFile(f.path, opts))
                adjustViewBounds = true
                maxHeight = dp(56); maxWidth = dp(140)
                setPadding(0, 0, dp(10), 0)
            }
            root.addView(row(img, weighted(text(name)), btn("Delete") {
                AlertDialog.Builder(this).setMessage("Delete picture \"$name\"?")
                    .setPositiveButton("Delete") { _, _ -> f.delete(); Template.forget(f); render() }
                    .setNegativeButton("Cancel", null).show()
            }))
        }
    }

    private fun renderTasks() {
        root.addView(heading("4. Tasks"))
        root.addView(text("A task runs its steps in order. If a required step's picture isn't found, the task stops and tries again next time.", 12f))
        cfg.tasks.forEachIndexed { ti, t ->
            val c = card()
            val cb = CheckBox(this).apply {
                text = t.name; textSize = 16f; isChecked = t.enabled
                setOnCheckedChangeListener { _, on -> t.enabled = on; save() }
            }
            val interval = EditText(this).apply {
                setText(t.intervalMin.toString()); inputType = InputType.TYPE_CLASS_NUMBER; minEms = 2
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        val v = s?.toString()?.toIntOrNull() ?: return
                        if (v >= 1) { t.intervalMin = v; save() }
                    }
                })
            }
            c.addView(row(weighted(cb), text("every "), interval, text(" min")))
            t.steps.forEachIndexed { si, s ->
                c.addView(row(
                    weighted(text("${si + 1}. ${s.summary()}", 13f)),
                    btn("↑") { if (si > 0) { t.steps.add(si - 1, t.steps.removeAt(si)); save(); render() } },
                    btn("Edit") { editStep(t, si) },
                    btn("✕") { t.steps.removeAt(si); save(); render() }
                ))
            }
            c.addView(row(
                btn("+ Add step") { editStep(t, -1) },
                btn("Rename") { renameTask(t) },
                btn("Delete task") {
                    AlertDialog.Builder(this).setMessage("Delete task \"${t.name}\"?")
                        .setPositiveButton("Delete") { _, _ -> cfg.tasks.removeAt(ti); save(); render() }
                        .setNegativeButton("Cancel", null).show()
                }
            ))
            root.addView(c)
        }
        root.addView(row(
            btn("+ Add task") { cfg.tasks.add(BotTask("New task")); save(); render() },
            btn("Reset tasks to default") {
                AlertDialog.Builder(this).setMessage("Replace all tasks with the default three? Pictures are kept.")
                    .setPositiveButton("Reset") { _, _ ->
                        val d = Config.defaults()
                        cfg.tasks.clear(); cfg.tasks.addAll(d.tasks); save(); render()
                    }
                    .setNegativeButton("Cancel", null).show()
            }
        ))
    }

    private fun renameTask(t: BotTask) {
        val e = EditText(this).apply { setText(t.name) }
        AlertDialog.Builder(this).setTitle("Task name").setView(e)
            .setPositiveButton("OK") { _, _ ->
                val n = e.text.toString().trim()
                if (n.isNotEmpty()) { t.name = n; save(); render() }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun editStep(t: BotTask, index: Int) {
        val s = if (index >= 0) t.steps[index].copy() else Step()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }

        val types = StepType.values()
        val typeSpin = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, types.map { it.label })
            setSelection(types.indexOf(s.type))
        }
        val names = (Store.templateNames(this) + cfg.usedTemplates() + "close_x").distinct()
        val tpl = AutoCompleteTextView(this).apply {
            setText(s.template); hint = "picture name, e.g. upgrade_button"; threshold = 0
            setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_dropdown_item_1line, names))
            setOnFocusChangeListener { _, f -> if (f) showDropDown() }
        }
        fun num(v: String, decimal: Boolean = false) = EditText(this).apply {
            setText(v)
            inputType = if (decimal) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            else InputType.TYPE_CLASS_NUMBER
        }
        val xE = num((s.x * 100).toInt().toString())
        val yE = num((s.y * 100).toInt().toString())
        val timeoutE = num(s.timeoutMs.toString())
        val waitE = num(s.waitMs.toString())
        val thrE = num((s.threshold * 100).toInt().toString())
        val opt = CheckBox(this).apply { text = "Optional (skip if not found)"; isChecked = s.optional }

        box.addView(text("Action")); box.addView(typeSpin)
        box.addView(text("Picture (for Find & tap)")); box.addView(tpl)
        box.addView(text("Fixed spot (for Tap a fixed spot): X % and Y % of the screen"))
        box.addView(row(weighted(xE), weighted(yE)))
        box.addView(text("Look for picture up to (ms)")); box.addView(timeoutE)
        box.addView(text("Wait after action (ms)")); box.addView(waitE)
        box.addView(text("Match needed % (lower = easier, more mistakes; 75–90)")); box.addView(thrE)
        box.addView(opt)

        AlertDialog.Builder(this)
            .setTitle(if (index >= 0) "Edit step" else "New step")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Save") { _, _ ->
                s.type = types[typeSpin.selectedItemPosition]
                s.template = Store.cleanName(tpl.text.toString())
                s.x = ((xE.text.toString().toFloatOrNull() ?: 50f) / 100f).coerceIn(0f, 1f)
                s.y = ((yE.text.toString().toFloatOrNull() ?: 50f) / 100f).coerceIn(0f, 1f)
                s.timeoutMs = (timeoutE.text.toString().toIntOrNull() ?: 3000).coerceIn(0, 120_000)
                s.waitMs = (waitE.text.toString().toIntOrNull() ?: 1200).coerceIn(0, 600_000)
                s.threshold = ((thrE.text.toString().toFloatOrNull() ?: 82f) / 100f).coerceIn(0.5f, 0.99f)
                s.optional = opt.isChecked
                if (s.type == StepType.FIND_TAP && s.template.isEmpty()) { toast("Picture name is needed"); return@setPositiveButton }
                if (index >= 0) t.steps[index] = s else t.steps.add(s)
                save(); render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renderSettings() {
        root.addView(heading("5. Settings"))
        val tol = EditText(this).apply {
            setText(cfg.colorTolerance.toString()); inputType = InputType.TYPE_CLASS_NUMBER; minEms = 3
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val v = s?.toString()?.toIntOrNull() ?: return
                    cfg.colorTolerance = v.coerceIn(5, 255); save()
                }
            })
        }
        root.addView(row(weighted(text("Colour tolerance (lower = stricter, ignores grey buttons better)")), tol))
        root.addView(text("Game app: " + cfg.gamePackage.ifEmpty { "not set yet (set automatically when you press ▶ in the game)" }, 12f))
        root.addView(text("The bot pauses when a different app is on screen.", 12f))
    }

    private fun renderLog() {
        root.addView(heading("6. Log"))
        val log = text(BotLog.text().ifEmpty { "Nothing yet." }, 11f).apply { typeface = Typeface.MONOSPACE }
        root.addView(row(btn("Refresh") { render() }, btn("Clear") { BotLog.clear(); render() }))
        root.addView(log)
    }
}
