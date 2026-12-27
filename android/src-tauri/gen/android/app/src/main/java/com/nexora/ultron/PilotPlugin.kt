package com.nexora.ultron

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import java.util.concurrent.Executors
import org.json.JSONObject

@InvokeArg
class RouteArgs {
    var url: String = ""
    var key: String = ""
    var body: String = ""
}

@InvokeArg
class FlyArgs {
    var request: String = ""
    var routes: Array<RouteArgs> = emptyArray()
}

/** Hands the app's requests to PilotService, which Android runs once the user allows it. */
@TauriPlugin
class PilotPlugin(private val activity: Activity) : Plugin(activity) {
    private val work = Executors.newSingleThreadExecutor()

    @Command
    fun state(invoke: Invoke) = invoke.resolve(JSObject().apply {
        put("state", if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) "old" else if (PilotService.on == null) "off" else "ready")
    })

    /** Android's own Accessibility page: only the user can switch Pilot on there. */
    @Command
    fun allow(invoke: Invoke) {
        activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        invoke.resolve()
    }

    @Command
    fun fly(invoke: Invoke) {
        val args = invoke.parseArgs(FlyArgs::class.java)
        if (args.request.startsWith("learn:")) return learn(invoke, args.request.removePrefix("learn:"))
        val service = PilotService.on ?: return invoke.reject("off")
        val kind = args.request.substringBefore(':')
        val rest = args.request.substringAfter(':')
        if (kind == "reels" || kind == "script") return work.execute {
            val said = if (kind == "script") service.script(rest.lines()) else rest.split(':').let { service.reels(it[0], it[1].toInt(), it[2].toInt()) }
            invoke.resolve(JSObject().apply { put("said", said) })
        }
        val routes = args.routes.filter { val u = Uri.parse(it.url); u.scheme == "https" && u.authority in CLOUDS && u.path?.endsWith("/chat/completions") == true }
            .map { PilotRoute(it.url, it.key, JSONObject(it.body)) }
        if (args.request.isBlank()) return invoke.reject("blank")
        work.execute { invoke.resolve(JSObject().apply { put("said", service.fly(args.request, routes)) }) }
    }

    /** Showing and forgetting work even with Pilot switched off. */
    private fun learn(invoke: Invoke, what: String) {
        val said = when (what) {
            "on" -> {
                if (PilotService.on == null) return invoke.reject("off")
                PilotLearn.set(activity, true)
                "Learning is on. I note only the hashtags of Instagram reels and YouTube Shorts you stay on, and keep them on this phone."
            }
            "off" -> {
                PilotLearn.set(activity, false)
                activity.runOnUiThread { PilotService.on?.hideMark() }
                "Learning is off."
            }
            "forget" -> { PilotLearn.forget(activity); "I've forgotten what I learned." }
            else -> PilotLearnRules.top(PilotLearn.counts(activity)).let {
                if (it.isEmpty()) "I haven't learned anything yet." else "You often watch: ${it.joinToString(" ")}."
            }
        }
        invoke.resolve(JSObject().apply { put("said", said) })
    }

    @Command
    fun halt(invoke: Invoke) {
        PilotService.on?.halt("You stopped me.")
        invoke.resolve()
    }

    private companion object {
        val CLOUDS = setOf("integrate.api.nvidia.com", "openrouter.ai", "generativelanguage.googleapis.com", "api.anthropic.com", "api.openai.com", "api.z.ai")
    }
}
