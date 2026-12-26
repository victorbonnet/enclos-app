package io.github.victorbonnet.enclos

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.EnclosTheme
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.stateDescription

/** Debug-only, launchable fake-data prototype for the usage disclosure. */
class UsageDisclosurePrototypeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { EnclosTheme { UsageDisclosurePrototypeScreen() } }
    }
}

@Composable
private fun UsageDisclosurePrototypeScreen() {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Scaffold(topBar = { TopAppBar(title = { Text("Agent") }) }) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
            Column(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("W", style = MaterialTheme.typography.titleLarge)
                Text("Worker", style = MaterialTheme.typography.titleLarge)
                Text("studio · lab/worker", style = MaterialTheme.typography.bodySmall)
            }
            PrototypeSection("Conversations") {
                PrototypeRow { Text("Home"); Text("Routines and the agent's notices come here.") }
                PrototypeRow { Text("New conversation") }
                PrototypeRow { Text("2 other conversations, in the conversations view.") }
            }
            PrototypeSection("Tasks · 2 going") {
                TaskRow("Review the updated privacy guide", "Blocked · 1 h")
                TaskRow("Check the release build", "Running · 8 min")
                TaskRow("Update the release notes", "Done · Notes are ready.")
            }
            PrototypeSection("Usage · last 24 hours") {
                PrototypeRow(Modifier.clickable(role = Role.Button, onClickLabel = if (expanded) "Hide usage details" else "Show usage details", onClick = { expanded = !expanded }).semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("846.2K tokens · 24h", style = MaterialTheme.typography.titleMedium)
                            Text("Input 845.8K · output 6.1K tokens", style = MaterialTheme.typography.bodySmall)
                        }
                        Text("›", modifier = Modifier.rotate(if (expanded) 90f else 0f))
                    }
                }
                if (expanded) {
                    PrototypeRow {
                        Text("846.2K tokens", style = MaterialTheme.typography.bodyLarge)
                        Text("Input 845.8K · output 6.1K tokens")
                        Text("Estimated cost: $0.42")
                        Text("All its calls: your conversations in the app, its routines and its other chats.")
                    }
                    PrototypeSection("Cost and tokens") {
                        PrototypeRow {
                            Text("Refresh", modifier = Modifier.clickable(role = Role.Button, onClick = {}).padding(vertical = 8.dp))
                            Text("24 hours       7 days       30 days")
                            Text("Cost                 Tokens")
                            Text("$0.42 over the last 24 hours", style = MaterialTheme.typography.bodyLarge)
                            Text("▂ ▄ ▆ █ ▅ ▇", style = MaterialTheme.typography.titleLarge)
                            Text("All its calls the host counts. Cost is the host's estimate from its price list: a guide, not a bill.")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrototypeSection(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 8.dp))
        content()
    }
}

@Composable
private fun PrototypeRow(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().then(modifier).padding(horizontal = 16.dp, vertical = 14.dp), content = content)
}

@Composable
private fun TaskRow(title: String, status: String) {
    PrototypeRow(Modifier.clickable(role = Role.Button, onClickLabel = "Open the task", onClick = {})) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("•", modifier = Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(status, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("›")
        }
    }
}
