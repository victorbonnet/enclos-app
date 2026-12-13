package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Design-only Compose mock. Static scroll offsets label review frames; no product behavior is implemented. */
@RunWith(org.robolectric.RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class LinkWarningScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val warning = "The link leaves this conversation for the browser. All of the address above goes to that website."
    private val hosts = listOf(
        "bank.example.account-check.collector.example",
        "bank.example.account-check.collector.example.sign-in.verify.example.attacker.invalid",
    )

    @Composable private fun Mock(host: String, stage: String) {
        val p = palette
        val scroll = rememberScrollState()
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Open this website?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Website name", style = Type.label, color = p.textMuted)
                    Text(host, style = Type.name, color = p.text, modifier = Modifier.testTag("full-host"))
                    Text("Full address", style = Type.label, color = p.textMuted)
                    Box(Modifier.heightIn(max = 64.dp).verticalScroll(rememberScrollState())) {
                        Text("https://$host/session/confirm?source=message", style = Type.code, color = p.textMuted)
                    }
                    Column(Modifier.heightIn(max = 144.dp).verticalScroll(scroll).padding(end = 4.dp)) {
                        Text(warning, style = Type.body, color = p.text, modifier = Modifier.testTag("warning"))
                        Spacer(Modifier.height(16.dp))
                        Text("Website name", style = Type.label, color = p.textMuted)
                        Text(host, style = Type.body, color = p.text, modifier = Modifier.testTag("host-repeat"))
                    }
                    Text(
                        when (stage) {
                            "before" -> "Scroll through the warning and website name to enable Open."
                            "during" -> "Keep scrolling: some content remains."
                            else -> "You have seen the full warning and website name."
                        }, style = Type.small, color = p.textMuted,
                    )
                    Text("The warning and website name above must both be seen before Open.", style = Type.small, color = p.textMuted)
                }
            },
            confirmButton = { TextButton(enabled = stage == "after", onClick = {}) { Text("Open") } },
            dismissButton = { TextButton(onClick = {}) { Text("Cancel") } },
        )
    }

    private fun draw(theme: String, stage: String, host: String) {
        val safe = if (host.length < 45) "ordinary" else "misleading"
        val look = Look(Phone.Small, dark = theme == "dark", fontScale = 2f)
        val file = compose.drawn("link-warning/$safe-$stage", look) { Mock(host, stage) }
        println("drew $file")
    }

    @Test fun ordinaryLightBefore() = draw("light", "before", hosts[0])
    @Test fun ordinaryLightDuring() = draw("light", "during", hosts[0])
    @Test fun ordinaryLightAfter() = draw("light", "after", hosts[0])
    @Test fun ordinaryDarkBefore() = draw("dark", "before", hosts[0])
    @Test fun ordinaryDarkDuring() = draw("dark", "during", hosts[0])
    @Test fun ordinaryDarkAfter() = draw("dark", "after", hosts[0])
    @Test fun misleadingLightBefore() = draw("light", "before", hosts[1])
    @Test fun misleadingLightDuring() = draw("light", "during", hosts[1])
    @Test fun misleadingLightAfter() = draw("light", "after", hosts[1])
    @Test fun misleadingDarkBefore() = draw("dark", "before", hosts[1])
    @Test fun misleadingDarkDuring() = draw("dark", "during", hosts[1])
    @Test fun misleadingDarkAfter() = draw("dark", "after", hosts[1])
}
