package dev.repos.client

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@Composable
fun RunBadge(run: JSONObject) {
    val scheme = MaterialTheme.colorScheme
    val (text, color) = if (run.str("status") != "completed") (if (run.str("status") == "in_progress") "Running" else "Waiting") to scheme.tertiary
    else when (run.str("conclusion")) {
        "success" -> "Passed" to scheme.primary
        "failure", "timed_out", "startup_failure" -> "Failed" to scheme.error
        "cancelled" -> "Cancelled" to scheme.secondary
        "action_required" -> "Needs approval" to scheme.error
        "neutral" -> "Neutral" to scheme.secondary
        "stale" -> "Out of date" to scheme.secondary
        else -> "Skipped" to scheme.secondary
    }
    Badge(text, color)
}

@Composable
fun RunListScreen(screen: RunList) {
    val app = LocalApp.current
    val address = path("/repos/", screen.repo) + "/actions"
    val pages = keep("pages") { Pages(app) { app.api!!.get("$address/runs?per_page=${Pages.SIZE}&page=$it").obj.list("workflow_runs") } }
    val repo = app.repos[screen.repo]
    Page("Actions", screen.repo, fab = {
        if (repo?.at("permissions")?.optBoolean("push") == true) ExtendedFloatingActionButton({ start(app, address, repo.text("default_branch"), pages) }) {
            Icon(Icons.Rounded.PlayArrow, null)
            Text("Run workflow", Modifier.padding(start = 12.dp))
        }
    }) { padding ->
        PagedList(pages, "No runs yet.", Modifier.padding(padding)) { run, pos ->
            Item(run.str("display_title") ?: run.optString("name"), "${run.str("name")} #${run.optInt("run_number")} · ${run.str("head_branch")} · ${ago(run.str("created_at"))}", pos = pos, badge = { RunBadge(run) }, face = Face(run.at("triggering_actor") ?: run.at("actor"))) {
                app.open(RunView(screen.repo, run.optLong("id")))
            }
        }
    }
}

private fun start(app: AppState, address: String, branch: String, pages: Pages) = app.act {
    val all = app.api!!.get("$address/workflows?per_page=100").obj.list("workflows").filter { it.str("state") == "active" }
    if (all.isEmpty()) throw ApiError(0, "This repo has no workflows.")
    val names = all.map { it.text("name") }
    app.form = Form(
        "Run workflow", "It must allow being started by hand.",
        listOf(Choice("", names[0], names), TextInput("Branch", branch, required = true), TextInput("Inputs, one per line: name=value", lines = 2)), "Run",
    ) { a ->
        val inputs = JSONObject()
        a.text(2).lines().filter { '=' in it }.forEach { inputs.put(it.substringBefore('=').trim(), it.substringAfter('=').trim()) }
        app.api!!.post("$address/workflows/${all[names.indexOf(a.text(0))].optLong("id")}/dispatches", json("ref" to a.text(1), "inputs" to inputs))
        app.toast("Started. It shows up here in a few seconds.")
        pages.reload()
    }
}

private class Run(val info: JSONObject, val jobs: List<JSONObject>, val artifacts: List<JSONObject>)

@Composable
fun RunScreen(screen: RunView) {
    val app = LocalApp.current
    val repo = path("/repos/", screen.repo) + "/actions"
    val address = "$repo/runs/${screen.id}"
    val load = keep("load") {
        Load(app) {
            val api = app.api!!
            Run(api.get(address).obj, api.get("$address/jobs?per_page=100").obj.list("jobs"), api.get("$address/artifacts?per_page=100").obj.list("artifacts"))
        }
    }
    val download = rememberDownload()
    val run = load.value?.info
    fun send(action: String, message: String) = app.act { app.api!!.post("$address/$action"); app.toast(message); load.reload() }
    Page(run?.str("display_title") ?: "Run", run?.let { "${it.str("name")} #${it.optInt("run_number")}" }, flat = true, actions = {
        if (run != null) Menu(
            if (run.str("status") == "completed") "Run again" to { send("rerun", "Started again") } else "Cancel" to { send("cancel", "Cancelling") },
            if (run.str("conclusion") == "failure") "Run failed jobs again" to { send("rerun-failed-jobs", "Started again") } else null,
            "Delete run" to { app.form = Form("Delete this run?", "Its logs are deleted too.", ok = "Delete", danger = true) { app.api!!.delete(address); app.backAndReload() } },
        )
    }) { padding ->
        Loaded(load, Modifier.padding(padding)) { now ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 48.dp)) {
                now.jobs.forEach { job ->
                    val steps = job.list("steps").map<JSONObject, @Composable (Pos) -> Unit> { step ->
                        { pos -> Item(step.text("name"), pos = pos, badge = { if (step.str("conclusion") != "success") RunBadge(step) }) }
                    }
                    Group(null, {
                        Item(job.text("name"), "Open the log", Icons.Rounded.PlayArrow, it, badge = { RunBadge(job) }) { app.open(JobLog(screen.repo, job.optLong("id"), job.text("name"))) }
                    }, *steps.toTypedArray())
                    Column(Modifier.padding(top = 16.dp)) {}
                }
                if (now.artifacts.isNotEmpty()) Group("Files from this run", *now.artifacts.map<JSONObject, @Composable (Pos) -> Unit> { file ->
                    { pos ->
                        Item(file.text("name"), if (file.optBoolean("expired")) "Expired" else size(file.optLong("size_in_bytes")), DownloadIcon, pos) {
                            download(file.text("name") + ".zip", "$repo/artifacts/${file.optLong("id")}/zip", Api.JSON)
                        }
                    }
                }.toTypedArray())
            }
        }
    }
}

private val Stamp = Regex("^\uFEFF?\\d{4}-\\d\\d-\\d\\dT[\\d:.]+Z ")
private val Colors = Regex("\u001B\\[[\\d;]*m")

@Composable
fun JobLogScreen(screen: JobLog) {
    val app = LocalApp.current
    val load = keep("load") {
        Load(app) {
            // Each line starts with a long timestamp that only takes up room on a phone.
            val log = app.api!!.get("${path("/repos/", screen.repo)}/actions/jobs/${screen.id}/logs")
            withContext(Dispatchers.Default) { log.text.lineSequence().joinToString("\n") { it.replace(Stamp, "").replace(Colors, "") } }
        }
    }
    Page(screen.name, "Log", flat = true) { padding -> Loaded(load, Modifier.padding(padding)) { Code(it) } }
}
