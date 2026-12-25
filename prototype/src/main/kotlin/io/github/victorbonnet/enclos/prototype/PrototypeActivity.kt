package io.github.victorbonnet.enclos.prototype

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.*
import io.github.victorbonnet.enclos.ui.Shapes

/** Fake-data-only host update concept. No bridge or updater is called. */
class PrototypeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial = directState()
        setContent { EnclosTheme { HostUpdatePrototype(initial) } }
    }

    /**
     * Test and capture only: in a debuggable build, [EXTRA_DIRECT_STATE] opens a scenario
     * without a selector tap. Missing or unknown keys leave startup unchanged.
     */
    private fun directState(): Scenario {
        val key = intent?.getStringExtra(EXTRA_DIRECT_STATE) ?: return Scenario()
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return Scenario()
        // Simulate the restart control on Restored without adding a selector menu entry.
        if (key == "Restored.restarted") return Scenario().show(Stage.Restored).restarted()
        val fixture = fixtures.firstOrNull { it.key == key }
            ?: return Scenario().also { android.util.Log.w("HostUpdatePrototype", "Ignored unknown direct state") }
        return fixture.apply(Scenario())
    }

    companion object {
        /** A selector fixture key or the direct-only `Restored.restarted`. */
        const val EXTRA_DIRECT_STATE = "io.github.victorbonnet.enclos.prototype.DIRECT_STATE"
    }
}

// Match the two controls used here without compiling the app-dependent Parts.kt.
@Composable
private fun AppBar(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(64.dp).padding(start = 4.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun ActionButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.defaultMinSize(minHeight = 48.dp).clip(Shapes.control)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Type.label, color = if (enabled) palette.accent else palette.textFaint,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private const val HOST_PAGE = "Host page"
private const val PREVIEW = "Preview and confirmation"
private const val OPERATION = "Operation"
private const val RESULT = "Result"
private const val AFTER_RESTART = "After a simulated app restart"

/** [reviewed] stages show or follow a reviewed preview, so they carry a snapshot. */
private enum class Stage(val group: String, val label: String, val reviewed: Boolean = false) {
    Available(HOST_PAGE, "Update available"),
    CheckLoading(HOST_PAGE, "Check · loading"),
    UpToDate(HOST_PAGE, "Check · up to date"),
    CheckDisabled(HOST_PAGE, "Check · turned off"),
    CannotTell(HOST_PAGE, "Check · cannot tell"),
    WaitingRelease(HOST_PAGE, "Waiting for a Release"),
    Custom(HOST_PAGE, "Custom or unmarked build"),
    Legacy(HOST_PAGE, "Host update not supported"),
    Preview(PREVIEW, "Review update", true),
    Confirm(PREVIEW, "Confirmation", true),
    StalePreview(PREVIEW, "Refused · preview out of date", true),
    Refused(PREVIEW, "Refused · preflight failed", true),
    Waiting(OPERATION, "Waiting for host", true),
    Running(OPERATION, "In progress", true),
    Interrupted(OPERATION, "Connection interrupted", true),
    Checking(OPERATION, "Checking operation", true),
    Unknown(OPERATION, "Unknown / unreachable", true),
    Restored(RESULT, "Failed · rollback confirmed", true),
    NotRestored(RESULT, "Failed · service not restored", true),
    Recovery(RESULT, "Recovery needed", true),
    Success(RESULT, "Completed", true),
}

private const val ORIGINAL_BUILD = "Release 1.4.2 · build 142"
private const val DEV_INSTALLED = "Dev 1.4.4 · build 151"
private const val CUSTOM_BUILD = "Custom build · no Release or Dev mark"
private const val LEGACY_BUILD = "version not reported by this host's bridge"
private const val FAKE_OPERATION = "op-0193"

/** Stages whose outcome the fixture can keep across a simulated app restart. */
private val restartable = setOf(Stage.Unknown, Stage.Success, Stage.Restored, Stage.NotRestored, Stage.Recovery)

/** Outcomes that stay until the host reports a result, so they offer no Dismiss. */
private val unresolved = setOf(Stage.Unknown, Stage.Recovery)

/** What the fake host answers when the person confirms; chosen in Preview with a prototype control. */
private val confirmAnswers = listOf(
    Stage.Running to "Starts the update",
    Stage.StalePreview to "Refuses: preview out of date",
    Stage.Refused to "Refuses: a preflight check fails",
)

private data class Preview(
    val track: String,
    val build: String = "$track 1.4.3 · build 143",
    val commit: String = "7ac41d2",
    val workflow: String = "Enclos $track workflow",
    val notes: String = "Maintenance and compatibility updates",
    val affected: String = "The host bridge will restart. In research, the proxy and runtime will stop. " +
        "In ops, both services are already stopped.",
)

// The selector can jump straight to any fixture, including the actual confirmation dialog.
private data class Scenario(
    val stage: Stage = Stage.Available,
    val offer: Preview = Preview("Release"),
    val snapshot: Preview? = null,
    /** The installed build the fake host reports. Only Success changes what is installed. */
    val installed: String = ORIGINAL_BUILD,
    /** The Dev opt-in warning is open; nothing has changed yet. */
    val devWarning: Boolean = false,
    /** The fake host's answer to the next confirmation. */
    val confirmAnswer: Stage = Stage.Running,
    /** Set when the outcome was kept across a simulated app restart. */
    val retained: Boolean = false,
    /** Where a loading check returns; null when the selector opened it, so it stays loading. */
    val checkReturn: Stage? = null,
    /** The person acknowledged the Unknown manual retry warning; local presentation only, the operation is unchanged. */
    val retryWarningAcknowledged: Boolean = false,
) {
    // Track changes are modelled only from the original Release build; elsewhere the radios are read-only.
    val canSelectTrack get() =
        (stage == Stage.Available || stage == Stage.Preview || stage == Stage.UpToDate) && installed == ORIGINAL_BUILD

    val label get() = when {
        devWarning -> "Dev opt-in warning"
        retained -> "${stage.label} · kept after restart"
        else -> stage.label
    }

    /** Choosing Dev asks first; choosing Release changes the track at once. Neither installs anything. */
    fun selectTrack(track: String) = when {
        !canSelectTrack || track == offer.track -> this
        track == "Dev" -> copy(devWarning = true)
        else -> Scenario(offer = Preview(track), confirmAnswer = confirmAnswer)
    }

    fun confirmDev() = Scenario(offer = Preview("Dev"), confirmAnswer = confirmAnswer)

    fun cancelDev() = copy(devWarning = false)

    fun show(next: Stage): Scenario {
        // Waiting for a Release only exists on the Release track.
        val base = if (next == Stage.WaitingRelease) Scenario(confirmAnswer = confirmAnswer) else this
        return base.copy(
            stage = next,
            snapshot = if (next.reviewed) base.snapshot ?: base.offer else null,
            installed = when (next) {
                Stage.WaitingRelease -> DEV_INSTALLED
                Stage.Custom -> CUSTOM_BUILD
                Stage.Legacy -> LEGACY_BUILD
                else -> ORIGINAL_BUILD
            },
            devWarning = false,
            retained = false,
            checkReturn = null,
            retryWarningAcknowledged = false,
        )
    }

    /** A fresh copy of the offer: a new preview the person reviews again. */
    fun refreshPreview() = show(Stage.Preview).copy(snapshot = offer.copy())

    /** The fake host now reports the reviewed build as installed and finds nothing newer. */
    fun dismissSuccess() = Scenario(
        stage = Stage.UpToDate, offer = offer, installed = requireNotNull(snapshot).build, confirmAnswer = confirmAnswer,
    )

    /** Simulated restart: only this in-memory fake record survives; nothing is written to the phone. */
    fun restarted() = copy(retained = true, devWarning = false, checkReturn = null, retryWarningAcknowledged = false)

    /** Clears only the local warning; stage, snapshot and the fake operation stay as they were. */
    fun acknowledgeRetryWarning() = copy(retryWarningAcknowledged = true)

    fun advance(from: Stage, reviewed: Preview): Scenario = when {
        stage != from -> this
        reviewed !== snapshot || reviewed != offer -> show(Stage.Available)
        stage == Stage.Preview -> show(Stage.Confirm)
        stage == Stage.Confirm -> show(confirmAnswer)
        else -> this
    }
}

/** [key] names the fixture for [PrototypeActivity.EXTRA_DIRECT_STATE]; it is never shown. */
private class Fixture(val group: String, val label: String, val key: String, val apply: (Scenario) -> Scenario)

/** Every deterministic fixture the state selector can open, grouped as shown in its menu. */
private val fixtures: List<Fixture> = buildList {
    Stage.entries.forEach { stage ->
        add(Fixture(stage.group, stage.label, stage.name) { it.show(stage) })
        if (stage == Stage.Available) {
            add(Fixture(HOST_PAGE, "Dev opt-in warning", "DevWarning") { Scenario(confirmAnswer = it.confirmAnswer, devWarning = true) })
        }
    }
    listOf(Stage.Success, Stage.NotRestored, Stage.Unknown, Stage.Recovery).forEach { stage ->
        add(Fixture(AFTER_RESTART, "${stage.label} · kept after restart", "${stage.name}.restarted") { it.show(stage).restarted() })
    }
}.sortedBy { listOf(HOST_PAGE, PREVIEW, OPERATION, RESULT, AFTER_RESTART).indexOf(it.group) }

private val fixtureGroups = fixtures.groupBy { it.group }

@Composable
private fun HostUpdatePrototype(initial: Scenario = Scenario()) {
    val p = palette
    val context = LocalContext.current
    var scenario by remember { mutableStateOf(initial) }
    val stage = scenario.stage
    val track = scenario.offer.track
    val snapshot = scenario.snapshot
    var showStageMenu by remember { mutableStateOf(false) }
    // A simulated app restart rebuilds the screen's own state; only the fake operation record is kept.
    var launches by remember { mutableIntStateOf(0) }
    val scroll = key(launches) { rememberScrollState() }

    val dark = isSystemInDarkTheme()
    LaunchedEffect(dark) {
        val bars = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
        context.findActivity()?.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    }

    fun moveTo(next: Stage) {
        scenario = scenario.show(next)
    }

    GlassScaffold(
        insets = WindowInsets.navigationBars,
        top = { AppBar {
            Text("Host update", style = Type.heading, color = p.text, modifier = Modifier.weight(1f).semantics { heading() })
            Text("PROTOTYPE · FAKE DATA", style = Type.meta, color = p.accent)
        } },
    ) { room ->
        Column(Modifier.fillMaxSize().background(p.bg).verticalScroll(scroll).padding(room).padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("laptop · personal host", style = Type.code, color = p.textMuted)
            Text("Enclos itself", style = Type.titleLarge, color = p.text, modifier = Modifier.semantics { heading() })
            Text("This changes the Enclos host. Sandbox runtime updates are separate.", style = Type.body, color = p.textMuted)
            if (stage.group == HOST_PAGE) {
                Text("Proposed · host update is not supported on macOS hosts yet. Getting a host to 0.7.0 is a one-time manual upgrade on the host; this prototype does not perform it. Fake data.", style = Type.small, color = p.textMuted)
            }
            Card(colors = CardDefaults.cardColors(containerColor = p.surface), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Update track", style = Type.label, color = p.textMuted)
                    if (stage == Stage.Legacy) {
                        Text("Not available · this host's bridge cannot set an update track.", style = Type.small, color = p.textMuted)
                    } else {
                        Column(Modifier.fillMaxWidth().selectableGroup()) {
                            listOf("Release", "Dev").forEach { option ->
                                val selected = stage != Stage.Custom && track == option
                                Row(Modifier.fillMaxWidth().selectable(selected, enabled = scenario.canSelectTrack, role = Role.RadioButton) {
                                    scenario = scenario.selectTrack(option)
                                }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(selected = selected, onClick = null, enabled = scenario.canSelectTrack, modifier = Modifier.size(48.dp))
                                    Column(Modifier.padding(start = 8.dp)) {
                                        Text(option, style = Type.name, color = p.text)
                                        Text(if (option == "Release") "Default · stable, published builds" else "Development builds · not tested by hand · asks before switching", style = Type.small, color = p.textMuted)
                                    }
                                }
                            }
                        }
                        if (!scenario.canSelectTrack) Text(when (stage) {
                            Stage.Custom -> "A custom build follows no track. Shown read-only."
                            Stage.WaitingRelease -> "Release was chosen while Dev build 151 was installed. Switching back is not modelled in this fixture."
                            Stage.UpToDate -> "Track changes after an update are not modelled in this fixture."
                            else -> "Track selection is read-only in this state."
                        }, style = Type.small, color = p.textMuted)
                    }
                    Text("Track changes do not install an update.", style = Type.small, color = p.textMuted)
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = p.surface), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (scenario.retained) {
                        Text("Kept from before the app restarted · fake operation $FAKE_OPERATION. Simulated: the screen was rebuilt from an in-memory fake record; nothing is stored on this phone.", style = Type.small, color = p.accent)
                    }
                    val installed = when (stage) {
                        Stage.Success -> "Installed · ${requireNotNull(snapshot).build}"
                        Stage.Waiting, Stage.Running, Stage.Interrupted, Stage.Checking, Stage.Unknown, Stage.Recovery -> "Before update · ${scenario.installed}"
                        else -> "Installed · ${scenario.installed}"
                    }
                    Text(installed, style = Type.label, color = p.text)
                    if (scenario.canSelectTrack && track == "Dev") Text("Selected Dev track · changes no installed files", style = Type.small, color = p.textMuted)
                    if (stage == Stage.WaitingRelease) Text("Selected Release track · changes no installed files", style = Type.small, color = p.textMuted)
                    Text("PROPOSED capability · Not available on a real host", style = Type.small, color = p.accent)
                    Text(when(stage) {
                        Stage.Available -> "A newer $track build is shown here when the host can verify one."
                        Stage.CheckLoading -> "Asking the host whether a newer $track build exists. Nothing is offered until it answers."
                        Stage.UpToDate -> "Up to date. The host found no $track build newer than ${scenario.installed}."
                        Stage.CheckDisabled -> "Update checks are turned off on this host, so it does not look for new builds and nothing is offered."
                        Stage.CannotTell -> "Cannot tell whether a newer build exists: the host's last check could not reach the release service. Nothing is offered until a build can be verified."
                        Stage.WaitingRelease -> "Waiting for a Release. The installed Dev build is newer than every Release, and Enclos never installs an older build. The first Release that includes build 151 will be offered."
                        Stage.Custom -> "No update offered. This is a custom or unmarked build, so the host never replaces it. To follow Release or Dev, install a marked build on the host by hand."
                        Stage.Legacy -> "Host update is not supported by this host's bridge. Update Enclos on the host itself. Sandboxes, agents and conversations on this host keep working."
                        Stage.StalePreview -> "Not updated. The host refused this confirmation because the preview expired or the host changed after you reviewed it."
                        Stage.Refused -> "Not updated. A preflight check failed on the host before anything was stopped."
                        Stage.NotRestored -> "Update failed. The host confirmed restoration of the previous Enclos binary and host state database, but one service did not return to its earlier state."
                        Stage.Preview -> "Preview is read-only. Check every affected sandbox and service before confirming."
                        Stage.Confirm -> "Confirm once for this host-wide update. This state is shown in the confirmation dialog."
                        Stage.Waiting -> "The update request is waiting for the host to accept it. No files have been installed and no service has been stopped yet. Check this operation again when the host responds."
                        Stage.Running -> "Update in progress. If the connection ends, check this operation after reconnecting."
                        Stage.Interrupted -> "Connection lost during the update. The operation may have reached the host; its outcome is not known."
                        Stage.Checking -> "Checking the status of this operation. No update request is sent."
                        Stage.Unknown -> "Host unreachable. Outcome unknown; reconnect only checks this operation. No update is resent."
                        Stage.Restored -> "Update failed. The host confirmed restoration of the previous Enclos binary and host state database. Some service states remain unverified."
                        Stage.Recovery -> "Recovery required. Files are not confirmed restored and the host may need repair. Do not start another update."
                        Stage.Success -> "Update complete · ${requireNotNull(snapshot).build}. The host bridge is running."
                    }, style = Type.body, color = p.text, modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                    })
                    if (stage == Stage.Available) Text("${scenario.offer.build}\nNotes · ${scenario.offer.notes}", style = Type.small, color = p.textMuted)
                    if (stage == Stage.CheckLoading) LinearProgressIndicator(
                        color = p.accent,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Checking for updates" },
                    )
                }
            }
            if (stage == Stage.Available) {
                ActionButton("Review preview") { moveTo(Stage.Preview) }
            }
            if (stage == Stage.CheckLoading) {
                val back = scenario.checkReturn
                if (back == null) {
                    Text("Prototype · this fixture stays loading. Choose a check result in the state selector.", style = Type.small, color = p.accent)
                } else {
                    Text("Prototype · the fake host answers “cannot tell” again.", style = Type.small, color = p.accent)
                    LaunchedEffect(stage, back) { kotlinx.coroutines.delay(900); moveTo(back) }
                }
            }
            if (stage == Stage.UpToDate || stage == Stage.CheckDisabled || stage == Stage.Custom) {
                Text("No update is offered, so there is nothing to review.", style = Type.small, color = p.textMuted)
            }
            if (stage == Stage.CannotTell) {
                Text("Last check · 25 min ago · fake data", style = Type.code, color = p.textMuted)
                ActionButton("Check again") {
                    scenario = scenario.copy(stage = Stage.CheckLoading, checkReturn = Stage.CannotTell)
                }
            }
            if (stage == Stage.WaitingRelease) {
                Text("Installed Dev build 151 · newest Release build 148 · fake data", style = Type.code, color = p.textMuted)
            }
            if (stage == Stage.Custom) {
                Text("Proposed guidance · install a marked Release or Dev build on the host by hand. The app never offers to replace this build.", style = Type.small, color = p.text)
            }
            if (stage == Stage.Legacy) {
                Text("Fallback · no host-update control is shown. Other controls for this host are unchanged.", style = Type.small, color = p.text)
            }
            if (stage == Stage.Preview || stage == Stage.Confirm) {
                val preview = requireNotNull(snapshot)
                Text("Before you continue", style = Type.label, color = p.text)
                Text("The host may restart services. Newer session or network records may be lost if data is restored. Policies, secrets and sandbox home contents are not rolled back; actions already performed by agents cannot be undone.", style = Type.small, color = p.textMuted)
                Text("Preview · fake host laptop · proposed provenance: ${preview.workflow} · verified mark required", style = Type.small, color = p.text)
                Text("Target · ${preview.build} · commit ${preview.commit} · SHA-256 verified (fake data)", style = Type.code, color = p.text)
                Text("Notes · ${preview.notes}", style = Type.small, color = p.textMuted)
                Text("Affected · ${preview.affected}", style = Type.small, color = p.textMuted)
                Text("Preview and all host-update behavior are proposed. This screen uses fake data only.", style = Type.small, color = p.accent)
                ActionButton("Update…", enabled = stage == Stage.Preview) {
                    scenario = scenario.advance(Stage.Preview, preview)
                }
                if (stage == Stage.Preview) {
                    Text("Prototype · fake host answer to confirmation", style = Type.label, color = p.accent)
                    Column(Modifier.fillMaxWidth().selectableGroup()) {
                        confirmAnswers.forEach { (answer, text) ->
                            Row(Modifier.fillMaxWidth().selectable(scenario.confirmAnswer == answer, role = Role.RadioButton) {
                                scenario = scenario.copy(confirmAnswer = answer)
                            }, verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = scenario.confirmAnswer == answer, onClick = null, modifier = Modifier.size(48.dp))
                                Text(text, style = Type.small, color = p.text, modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
            }
            if (stage == Stage.StalePreview || stage == Stage.Refused) {
                val reviewed = requireNotNull(snapshot)
                Text("Reviewed · ${reviewed.build} · commit ${reviewed.commit}", style = Type.code, color = p.textMuted)
                if (stage == Stage.Refused) {
                    Text("Preflight checks · fake data", style = Type.label, color = p.text)
                    Text("Passed · provenance and SHA-256\nPassed · binary owned and writable by this install\nPassed · migration and plugin compatibility\nFailed · disk space: 1.2 GB free, 3.4 GB needed for database copies", style = Type.body, color = p.text)
                } else {
                    Text("This preview can no longer authorize an update.", style = Type.small, color = p.text)
                }
                Text("Nothing changed on the host: no service was stopped and no file was installed.", style = Type.body, color = p.text)
                if (stage == Stage.StalePreview) {
                    ActionButton("Review a fresh preview") { scenario = scenario.refreshPreview() }
                } else {
                    ActionButton("Back to update") { moveTo(Stage.Available) }
                }
            }
            if (stage == Stage.Interrupted) ActionButton("Reconnect and check") { moveTo(Stage.Checking) }
            if (stage == Stage.Checking) {
                LaunchedEffect(stage) { kotlinx.coroutines.delay(900); moveTo(Stage.Unknown) }
            }
            if (stage == Stage.Unknown) {
                ActionButton("Check operation again") { moveTo(Stage.Checking) }
                if (!scenario.retryWarningAcknowledged) {
                    Text("Proposed manual retry warning · fake data", style = Type.label, color = p.accent)
                    Text("The earlier operation $FAKE_OPERATION may still finish on the host. Acknowledging this warning only clears it from this screen: it does not erase the earlier operation or show that it stopped. A new attempt would need a fresh preview, an explicit confirmation and a new operation identity.", style = Type.small, color = p.text)
                    ActionButton("Acknowledge warning") { scenario = scenario.acknowledgeRetryWarning() }
                } else {
                    Text("Warning acknowledged on this screen only · operation $FAKE_OPERATION is still unknown. Mock flow · fake data.", style = Type.small, color = p.textMuted)
                }
            }
            if (stage == Stage.Success) {
                Text("research · Proxy and runtime restarted and are running.", style = Type.body, color = p.text)
                Text("ops · Proxy and runtime remained stopped.", style = Type.body, color = p.text)
                ActionButton("Dismiss") { scenario = scenario.dismissSuccess() }
            }
            if (stage == Stage.Restored) {
                Text("Host bridge · Running again.", style = Type.body, color = p.text)
                Text("research · Proxy running again. Runtime status unverified.", style = Type.body, color = p.text)
                Text("ops · Proxy remains stopped. Runtime status unverified.", style = Type.body, color = p.text)
                Text("Possible data loss · Newer session or network records may have been lost when the host state database was restored. Services running again does not show that those records were recovered. Proposed wording · fake data.", style = Type.small, color = p.text)
                ActionButton("Dismiss") { moveTo(Stage.Available) }
            }
            if (stage == Stage.NotRestored) {
                Text("Host bridge · Running again.", style = Type.body, color = p.text)
                Text("research · Proxy running again. Runtime was running before the update and did not start again.", style = Type.body, color = p.text)
                Text("ops · Proxy and runtime remain stopped, as before.", style = Type.body, color = p.text)
                Text("Proposed next step · check the research runtime on the host before using that sandbox.", style = Type.small, color = p.textMuted)
                ActionButton("Dismiss") { moveTo(Stage.Available) }
            }
            if (stage == Stage.Recovery) {
                Text("Do not retry the update. Keep this host available for recovery.", style = Type.small, color = p.textMuted)
                Text("Proposed recovery checklist · fake data", style = Type.label, color = p.text)
                Text("1. Preserve the operation record.\n2. Inspect host logs and verify the binary and databases.\n3. Verify each service before resuming.", style = Type.body, color = p.text)
            }
            if (scenario.retained && stage in unresolved) {
                Text("Unresolved · this outcome stays until the host reports a result, so it has no Dismiss.", style = Type.small, color = p.textMuted)
            }
            if (stage in restartable) {
                Text("Prototype controls", style = Type.label, color = p.accent)
                ActionButton("Simulate app restart") {
                    showStageMenu = false
                    launches++
                    scenario = scenario.restarted()
                }
            }
            ExposedDropdownMenuBox(
                expanded = showStageMenu,
                onExpandedChange = { showStageMenu = it },
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "Prototype state selector. Current state: ${scenario.label}"
                },
            ) {
                OutlinedTextField(
                    value = scenario.label,
                    onValueChange = {},
                    readOnly = true,
                    singleLine = false,
                    label = { Text("Prototype state") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showStageMenu) },
                    modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = p.text,
                        unfocusedTextColor = p.text,
                        focusedBorderColor = p.accent,
                        unfocusedBorderColor = p.textMuted,
                    ),
                )
                ExposedDropdownMenu(expanded = showStageMenu, onDismissRequest = { showStageMenu = false }) {
                    fixtureGroups.forEach { (group, options) ->
                        Text(group, style = Type.meta, color = p.textMuted,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() })
                        options.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label, style = Type.body, color = p.text) },
                                onClick = {
                                    showStageMenu = false
                                    scenario = option.apply(scenario)
                                },
                                modifier = Modifier.semantics {
                                    contentDescription = "Show prototype state: ${option.label}"
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (stage == Stage.Confirm) {
        val preview = requireNotNull(snapshot)
        AlertDialog(
            onDismissRequest = { moveTo(Stage.Preview) },
            title = { Text("Update this host?", style = Type.heading) },
            text = {
                Text(
                    "Host laptop · Install ${preview.build} (commit ${preview.commit})\n" +
                        "${preview.workflow} · ${preview.notes}\n\n${preview.affected}\n\n" +
                        "Policies, secrets and sandbox home contents are not rolled back. Newer session or network " +
                        "records may be lost, and agent actions cannot be undone. Fake preview only.",
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    style = Type.body,
                )
            },
            confirmButton = {
                TextButton(onClick = { scenario = scenario.advance(Stage.Confirm, preview) }) { Text("Confirm host update") }
            },
            dismissButton = { TextButton(onClick = { moveTo(Stage.Preview) }) { Text("Cancel") } },
        )
    }

    if (scenario.devWarning) {
        AlertDialog(
            onDismissRequest = { scenario = scenario.cancelDev() },
            title = { Text("Follow the Dev track?", style = Type.heading) },
            text = {
                Text(
                    "Dev builds are development builds that are not tested by hand. They can break this host's " +
                        "bridge, proxies or runtimes.\n\nChoosing Dev installs nothing now. A newer Dev build is offered " +
                        "here later and still needs its own preview and confirmation.\n\nYou can return to Release, but " +
                        "Enclos never installs an older build: the host then waits for a Release that includes the " +
                        "installed build.\n\nProposed behavior · draft wording · fake data only.",
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    style = Type.body,
                )
            },
            confirmButton = { TextButton(onClick = { scenario = scenario.confirmDev() }) { Text("Follow Dev") } },
            dismissButton = { TextButton(onClick = { scenario = scenario.cancelDev() }) { Text("Stay on Release") } },
        )
    }
}

private fun android.content.Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}
