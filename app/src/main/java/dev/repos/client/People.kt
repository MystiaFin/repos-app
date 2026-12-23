package dev.repos.client

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@Composable
fun PeopleScreen(screen: People) {
    val app = LocalApp.current
    val address = path("/repos/", screen.repo)
    val load = keep("load") { Load(app) { app.api!!.all("$address/collaborators") to app.api!!.all("$address/invitations") } }
    Page("People", screen.repo, fab = {
        ExtendedFloatingActionButton({
            app.form = Form("Invite", "They get an invitation from GitHub.", listOf(TextInput("Username", required = true)), "Invite") { a ->
                app.api!!.put("$address/collaborators/" + path(a.text(0)), JSONObject())
                load.reload()
            }
        }) { Icon(Icons.Rounded.Add, null); Text("Invite", Modifier.padding(start = 12.dp)) }
    }) { padding ->
        Loaded(load, Modifier.padding(padding)) { (people, invited) ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 112.dp)) {
                Group(null, *people.map { person(app, Face(it), it.str("role_name"), "$address/collaborators/" + path(it.text("login")), load::reload) }.toTypedArray())
                Group("Invited", *invited.mapNotNull { i -> i.at("invitee")?.let { person(app, Face(it), "Has not answered yet", "$address/invitations/${i.optLong("id")}", load::reload) } }.toTypedArray())
            }
        }
    }
}

private fun person(app: AppState, face: Face, detail: String?, address: String, reload: () -> Unit): @Composable (Pos) -> Unit = { pos ->
    val login = face.name
    Item(login, detail, pos = pos, face = face, trailing = if (login == app.me) null else ({
        IconButton({ app.form = Form("Remove $login?", ok = "Remove", danger = true) { app.api!!.delete(address); reload() } }) { Icon(Icons.Rounded.Delete, "Remove $login") }
    })) { app.open(UserView(login)) }
}
