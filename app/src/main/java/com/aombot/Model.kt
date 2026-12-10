package com.aombot

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class StepType(val label: String) {
    FIND_TAP("Find picture & tap it"),
    TAP_POINT("Tap a fixed spot"),
    WAIT("Just wait"),
    BACK("Press Back");
}

class Step(
    var type: StepType = StepType.FIND_TAP,
    var template: String = "",
    var x: Float = 0.5f,          // TAP_POINT: 0..1 of screen width
    var y: Float = 0.5f,          // TAP_POINT: 0..1 of screen height
    var optional: Boolean = false,
    var timeoutMs: Int = 3000,     // how long to look for the picture
    var waitMs: Int = 1200,        // pause after the action
    var threshold: Float = 0.82f   // similarity needed (0..1)
) {
    fun toJson(): JSONObject = JSONObject()
        .put("type", type.name).put("template", template)
        .put("x", x.toDouble()).put("y", y.toDouble())
        .put("optional", optional).put("timeoutMs", timeoutMs)
        .put("waitMs", waitMs).put("threshold", threshold.toDouble())

    fun summary(): String {
        val opt = if (optional) " (optional)" else ""
        return when (type) {
            StepType.FIND_TAP -> "Find & tap \"$template\"$opt"
            StepType.TAP_POINT -> "Tap spot ${(x * 100).toInt()}%, ${(y * 100).toInt()}%$opt"
            StepType.WAIT -> "Wait ${waitMs} ms"
            StepType.BACK -> "Press Back$opt"
        }
    }

    fun copy(): Step = fromJson(toJson())

    companion object {
        fun fromJson(o: JSONObject) = Step(
            type = runCatching { StepType.valueOf(o.optString("type")) }.getOrDefault(StepType.FIND_TAP),
            template = o.optString("template", ""),
            x = o.optDouble("x", 0.5).toFloat(),
            y = o.optDouble("y", 0.5).toFloat(),
            optional = o.optBoolean("optional", false),
            timeoutMs = o.optInt("timeoutMs", 3000),
            waitMs = o.optInt("waitMs", 1200),
            threshold = o.optDouble("threshold", 0.82).toFloat()
        )

        fun find(t: String, optional: Boolean = false, waitMs: Int = 1200) =
            Step(StepType.FIND_TAP, template = t, optional = optional, waitMs = waitMs)
    }
}

class BotTask(
    var name: String,
    var enabled: Boolean = true,
    var intervalMin: Int = 3,
    val steps: MutableList<Step> = mutableListOf()
) {
    fun toJson(): JSONObject {
        val arr = JSONArray()
        steps.forEach { arr.put(it.toJson()) }
        return JSONObject().put("name", name).put("enabled", enabled)
            .put("intervalMin", intervalMin).put("steps", arr)
    }

    companion object {
        fun fromJson(o: JSONObject): BotTask {
            val t = BotTask(o.optString("name", "Task"), o.optBoolean("enabled", true), o.optInt("intervalMin", 3))
            val arr = o.optJSONArray("steps") ?: JSONArray()
            for (i in 0 until arr.length()) t.steps.add(Step.fromJson(arr.getJSONObject(i)))
            return t
        }
    }
}

class Config(
    val tasks: MutableList<BotTask> = mutableListOf(),
    var colorTolerance: Int = 45,
    var gamePackage: String = ""
) {
    fun toJson(): JSONObject {
        val arr = JSONArray()
        tasks.forEach { arr.put(it.toJson()) }
        return JSONObject().put("tasks", arr).put("colorTolerance", colorTolerance)
            .put("gamePackage", gamePackage)
    }

    /** Picture names used by steps (so the user knows what to capture). */
    fun usedTemplates(): List<String> =
        tasks.flatMap { t -> t.steps.filter { it.type == StepType.FIND_TAP && it.template.isNotBlank() }.map { it.template } }
            .distinct()

    companion object {
        fun fromJson(o: JSONObject): Config {
            val c = Config(colorTolerance = o.optInt("colorTolerance", 45), gamePackage = o.optString("gamePackage", ""))
            val arr = o.optJSONArray("tasks") ?: JSONArray()
            for (i in 0 until arr.length()) c.tasks.add(BotTask.fromJson(arr.getJSONObject(i)))
            return c
        }

        fun defaults(): Config {
            val c = Config()
            c.tasks.add(BotTask("Auto building", true, 3, mutableListOf(
                Step.find("go_city", optional = true, waitMs = 2500),
                Step.find("builder_idle"),
                Step.find("upgrade_button"),
                Step.find("upgrade_confirm", optional = true),
                Step.find("free_button", optional = true),
                Step.find("close_x", optional = true)
            )))
            c.tasks.add(BotTask("Auto training", true, 4, mutableListOf(
                Step.find("go_city", optional = true, waitMs = 2500),
                Step.find("troops_ready", optional = true),
                Step.find("barracks_idle"),
                Step.find("train_button"),
                Step.find("close_x", optional = true)
            )))
            c.tasks.add(BotTask("Auto gathering", true, 5, mutableListOf(
                Step.find("go_map", optional = true, waitMs = 2500),
                Step.find("search_button"),
                Step.find("resource_icon"),
                Step.find("search_go", waitMs = 2000),
                Step(StepType.TAP_POINT, x = 0.5f, y = 0.5f, waitMs = 1500),
                Step.find("gather_button"),
                Step.find("march_button", waitMs = 1500)
            )))
            return c
        }
    }
}

object Store {
    private fun file(ctx: Context) = File(ctx.filesDir, "config.json")
    fun templatesDir(ctx: Context) = File(ctx.filesDir, "templates").apply { mkdirs() }
    fun templateFile(ctx: Context, name: String) = File(templatesDir(ctx), "$name.png")

    @Synchronized
    fun load(ctx: Context): Config {
        val f = file(ctx)
        if (!f.exists()) return Config.defaults().also { save(ctx, it) }
        return runCatching { Config.fromJson(JSONObject(f.readText())) }.getOrElse { Config.defaults() }
    }

    @Synchronized
    fun save(ctx: Context, c: Config) {
        val f = file(ctx)
        val tmp = File(f.parentFile, "config.json.tmp")
        tmp.writeText(c.toJson().toString(2))
        tmp.renameTo(f)
    }

    fun templateNames(ctx: Context): List<String> =
        (templatesDir(ctx).listFiles() ?: emptyArray())
            .filter { it.name.endsWith(".png") }
            .map { it.name.removeSuffix(".png") }
            .sorted()

    fun cleanName(s: String): String =
        s.trim().lowercase(Locale.US).replace(Regex("[^a-z0-9_]+"), "_").trim('_')
}

object BotLog {
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun add(msg: String) {
        lines.addLast("${fmt.format(Date())}  $msg")
        while (lines.size > 300) lines.removeFirst()
    }

    @Synchronized
    fun text(): String = lines.reversed().joinToString("\n")

    @Synchronized
    fun clear() = lines.clear()
}
