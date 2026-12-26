package io.github.victorbonnet.enclos

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.core.content.edit
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import io.github.victorbonnet.enclos.ui.LocalAgentPictures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.IconButton
import io.github.victorbonnet.enclos.ui.Glyphs
import io.github.victorbonnet.enclos.ui.AppBar
import io.github.victorbonnet.enclos.ui.Motion
import io.github.victorbonnet.enclos.ui.NavBar
import io.github.victorbonnet.enclos.ui.Tab
import io.github.victorbonnet.enclos.ui.applyTheme
import io.github.victorbonnet.enclos.ui.palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What fills the window: the first screen (its two views), or a full screen over it. */
internal sealed interface Route {
    data object Tabs : Route
    data object Pair : Route
    data class TeamWork(val fromSandbox: String? = null) : Route
    data object Settings : Route
    data object NewChat : Route
    data class ApprovalPage(val key: String) : Route
    /** The new conversation screen, set to ask [agent] (an address) why the policy request [key] was needed. */
    data class AskWhy(val key: String, val agent: String) : Route
    /** A conversation; when opened from the policy request [about], Back returns to that request. */
    data class Chat(val id: String, val about: String? = null) : Route
    /** Voice mode for the conversation [id], over its screen: Back returns to it, as it was opened ([about]). */
    data class Voice(val id: String, val about: String? = null) : Route
    /** All of the voice conversation [voice] of the conversation [id], opened from its line there. */
    data class VoiceTranscript(val id: String, val voice: String, val about: String? = null) : Route
    /** An agent's page (`host/sandbox/agent`), opened from its sandbox's page when [inSandbox]. */
    data class AgentPage(val address: String, val inSandbox: Boolean = false, val fromWork: TeamWork? = null) : Route
    data class RoutinesPage(val address: String, val fromAgent: Boolean = false, val inSandbox: Boolean = false) : Route
    /** An agent's model, opened from its page. */
    data class ModelPage(val address: String, val inSandbox: Boolean = false) : Route
    /** An agent's feature progress, opened from its page. */
    data class FeaturePage(val address: String, val inSandbox: Boolean = false) : Route

    /** A sandbox's page: `host/sandbox`. */
    data class SandboxPage(val address: String) : Route
    data class PolicyPage(val address: String) : Route
    data class HostPage(val name: String, val fromSettings: Boolean = false) : Route

    data class CreateSandbox(val host: String) : Route

    /** Where back leads: an agent opened from its sandbox's page goes back to it; the rest, to the tabs. */
    val up: Route get() = when {
        this is HostPage && fromSettings -> Settings
        this is PolicyPage -> SandboxPage(address)
        this is AskWhy -> ApprovalPage(key)
        this is Chat && about != null -> ApprovalPage(about)
        this is Voice -> Chat(id, about)
        this is VoiceTranscript -> Chat(id, about)
        this is RoutinesPage && fromAgent -> AgentPage(address, inSandbox)
        this is ModelPage -> AgentPage(address, inSandbox)
        this is FeaturePage -> AgentPage(address, inSandbox)
        this is AgentPage && fromWork != null -> fromWork
        this is TeamWork && fromSandbox != null -> SandboxPage(fromSandbox)
        this is AgentPage && inSandbox -> SandboxPage(address.substringBeforeLast('/'))
        else -> Tabs
    }

    /** The conversation it shows, if it shows one. */
    val conversation: String? get() = (this as? Chat)?.id ?: (this as? Voice)?.id ?: (this as? VoiceTranscript)?.id

    /** How deep it is: a move to a deeper route goes forward. */
    val depth: Int get() = when {
        this == Tabs -> 0
        else -> up.depth + 1
    }

    /** As saved across a configuration change. */
    fun save(): String = when (this) {
        Tabs -> "tabs"
        Pair -> "pair"
        is TeamWork -> fromSandbox?.let { "sandbox-work:$it" } ?: "team-work"
        Settings -> "settings"
        NewChat -> "new"
        is ApprovalPage -> "approval:$key"
        is AskWhy -> "ask-why:${joined(key, agent)}"
        is Chat -> about?.let { "request-chat:${joined(it, id)}" } ?: "chat:$id"
        // Voice mode does not outlive the app: restored, it is its conversation.
        is Voice -> Chat(id, about).save()
        is VoiceTranscript -> "voice-transcript:${joined(id, voice)}"
        is AgentPage -> when {
            fromWork?.fromSandbox != null -> "sandbox-work-agent:${joined(fromWork.fromSandbox, address)}"
            fromWork != null -> "work-agent:$address"
            inSandbox -> "sandbox-agent:$address"
            else -> "agent:$address"
        }
        is RoutinesPage -> (if (inSandbox) "sandbox-agent-routines:" else if (fromAgent) "agent-routines:" else "routines:") + address
        is ModelPage -> (if (inSandbox) "sandbox-agent-model:" else "agent-model:") + address
        is FeaturePage -> (if (inSandbox) "sandbox-agent-features:" else "agent-features:") + address
        is SandboxPage -> "sandbox:$address"
        is HostPage -> if (fromSettings) "settings-host:$name" else "host:$name"
        is PolicyPage -> "policy:$address"
        is CreateSandbox -> "create-sandbox:$host"
    }

    companion object {
        // Two host-given values in one saved string: each encoded, so neither can hold the space between them.
        fun joined(a: String, b: String) = java.net.URLEncoder.encode(a, "UTF-8") + " " + java.net.URLEncoder.encode(b, "UTF-8")
        fun split(saved: String): kotlin.Pair<String, String>? = saved.split(' ').takeIf { it.size == 2 }
            ?.let { (a, b) -> java.net.URLDecoder.decode(a, "UTF-8") to java.net.URLDecoder.decode(b, "UTF-8") }

        fun restore(saved: String): Route = when {
            saved == "pair" -> Pair
            saved == "team-work" -> TeamWork()
            saved.startsWith("sandbox-work:") -> TeamWork(saved.removePrefix("sandbox-work:"))
            saved == "settings" -> Settings
            saved == "new" -> NewChat
            saved.startsWith("approval:") -> ApprovalPage(saved.removePrefix("approval:"))
            saved.startsWith("settings-host:") -> HostPage(saved.removePrefix("settings-host:"), fromSettings = true)
            saved.startsWith("host:") -> HostPage(saved.removePrefix("host:"))
            saved.startsWith("chat:") -> Chat(saved.removePrefix("chat:"))
            saved.startsWith("ask-why:") -> split(saved.removePrefix("ask-why:"))?.let { (key, agent) -> AskWhy(key, agent) } ?: Tabs
            saved.startsWith("voice-transcript:") -> split(saved.removePrefix("voice-transcript:"))?.let { (id, voice) -> VoiceTranscript(id, voice) } ?: Tabs
            saved.startsWith("request-chat:") -> split(saved.removePrefix("request-chat:"))?.let { (about, id) -> Chat(id, about) } ?: Tabs
            saved.startsWith("sandbox-work-agent:") -> split(saved.removePrefix("sandbox-work-agent:"))?.let { (source, agent) ->
                AgentPage(agent, fromWork = TeamWork(source))
            } ?: Tabs
            saved.startsWith("work-agent:") -> AgentPage(saved.removePrefix("work-agent:"), fromWork = TeamWork())
            saved.startsWith("agent:") -> AgentPage(saved.removePrefix("agent:"))
            saved.startsWith("sandbox-agent:") -> AgentPage(saved.removePrefix("sandbox-agent:"), inSandbox = true)
            saved.startsWith("sandbox-agent-routines:") -> RoutinesPage(saved.removePrefix("sandbox-agent-routines:"), fromAgent = true, inSandbox = true)
            saved.startsWith("agent-routines:") -> RoutinesPage(saved.removePrefix("agent-routines:"), fromAgent = true)
            saved.startsWith("routines:") -> RoutinesPage(saved.removePrefix("routines:"))
            saved.startsWith("sandbox-agent-model:") -> ModelPage(saved.removePrefix("sandbox-agent-model:"), inSandbox = true)
            saved.startsWith("agent-model:") -> ModelPage(saved.removePrefix("agent-model:"))
            saved.startsWith("sandbox-agent-features:") -> FeaturePage(saved.removePrefix("sandbox-agent-features:"), inSandbox = true)
            saved.startsWith("agent-features:") -> FeaturePage(saved.removePrefix("agent-features:"))
            saved.startsWith("policy:") -> PolicyPage(saved.removePrefix("policy:"))
            saved.startsWith("sandbox:") -> SandboxPage(saved.removePrefix("sandbox:"))
            saved.startsWith("create-sandbox:") -> CreateSandbox(saved.removePrefix("create-sandbox:"))
            else -> Tabs
        }
    }
}

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()
    /** The unlock prompt: made with the activity, as the screen-lock page it may open requires. */
    /** The app lock's prompt; also what a policy decision asks before it is sent. */
    internal val unlocker = Unlocker(this)

    override fun onStart() {
        super.onStart()
        model.lock.returned()
        model.foreground()
    }

    override fun onResume() {
        super.onResume()
        // Locked: the prompt shows on its own as the app starts or comes back; the lock screen's button asks again.
        if (model.lock.promptNow(unlocker.asking)) unlock()
    }

    override fun onStop() {
        model.lock.stopped(unlocker.asking)
        model.background()
        super.onStop()
    }

    /** Asks the person to unlock the app. */
    private fun unlock() = unlocker.ask("Unlock Enclos") { ok, why -> model.lock.unlocked(ok, why) }

    /**
     * Another app's window drawn over this one could cover what a button
     * says and let a tap through to it (tapjacking). From Android 12 no
     * such window shows while this one does; before, a touch that comes
     * through one is dropped by the app's content.
     */
    private fun shield() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) window.setHideOverlayWindows(true)
        findViewById<android.view.View>(android.R.id.content).filterTouchesWhenObscured = true
    }

    /**
     * While the lock is on, the window is secure: no screenshot, recording
     * or cast shows the app, nor does the recent apps' picture of it (all
     * versions; the app's dialogs inherit it). From Android 13 the recent
     * apps also keep no picture at all.
     */
    private fun secure(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(!on)
    }

    /**
     * An `enclos://pair` link the system opened the app with: shown on the
     * pairing screen, which asks first. Or a notification tapped: its
     * conversation opens.
     */
    private fun open(intent: Intent?) {
        if (intent?.action == Notifier.OPEN_CONVERSATION) {
            val host = intent.getStringExtra(Notifier.EXTRA_HOST) ?: return
            val conversation = intent.getStringExtra(Notifier.EXTRA_CONVERSATION) ?: return
            model.openFromNotification(host, conversation)
            return
        }
        if (intent?.action == Notifier.OPEN_NEEDS_YOU) {
            model.openNeedsYou(intent.getStringExtra(Notifier.EXTRA_HOST) ?: return)
            return
        }
        val link = intent?.data?.takeIf { intent.action == Intent.ACTION_VIEW && it.scheme == "enclos" } ?: return
        model.opened(link.toString())
    }

    /** Asks once, on Android 13 and later, to show notifications: when push is on and a host is paired. */
    private val askNotifications = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}

    private fun askNotificationsOnce() {
        if (!PushSetup.configured || model.paired.isEmpty()) return
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("push", MODE_PRIVATE)
        if (prefs.getBoolean("asked", false)) return
        prefs.edit { putBoolean("asked", true) }
        askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        open(intent)
    }

    /** Android 10+ paints a scrim behind a 3-button navigation bar unless told not to: that is a band. */
    private fun clearNavigationBarScrim() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Edge to edge from the first frame, not after the first composition: the window never shows its
        // own background where a bar is; the navigation bar is transparent, with no contrast scrim.
        enableEdgeToEdge()
        clearNavigationBarScrim()
        applyTheme(this, model.theme.value)
        // Before the first frame, so none is drawn unsecured.
        secure(model.lock.on.value)
        shield()
        // Not again when the activity is recreated: the link was handled.
        if (savedInstanceState == null) open(intent)
        // The launch screen stays until what the phone kept for the first
        // screens is read, off the main thread, so the app does not open
        // empty and fill in; at most a second, should the read be slow.
        val content = findViewById<android.view.View>(android.R.id.content)
        val since = android.os.SystemClock.uptimeMillis()
        content.viewTreeObserver.addOnPreDrawListener(
            object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (!model.ready && android.os.SystemClock.uptimeMillis() - since < 1_000) return false
                    content.viewTreeObserver.removeOnPreDrawListener(this)
                    return true
                }
            },
        )
        setContent {
            // The system's light or dark until the person chooses; then theirs.
            val dark = model.theme.value.dark(isSystemInDarkTheme())
            // The status and navigation bars' icons, readable on the theme shown.
            LaunchedEffect(dark) {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                clearNavigationBarScrim()
            }
            val lockOn = model.lock.on.value
            LaunchedEffect(lockOn) { secure(lockOn) }
            // Once a host is paired, and not while the app is locked.
            val hosts = model.paired.size
            val locked = model.lock.locked.value
            LaunchedEffect(hosts, locked) { if (!locked) askNotificationsOnce() }
            EnclosTheme(dark) {
                CompositionLocalProvider(
                    LocalAgentPictures provides model.agentImages.pictures,
                    LocalDotChoices provides model.agentImages.dots.saved,
                ) {
                    LockGate(
                        model.lock.locked.value,
                        lockScreen = { LockScreen(model.lock, unlock = ::unlock, leave = { moveTaskToBack(true) }) },
                        screens = { Screens(model, unlocker::ask) },
                    )
                }
            }
        }
    }
}

/**
 * The screens and the moves between them. A full screen arrives from the
 * right over the tabs, which drift left; going back reverses it, and with
 * the back gesture the move follows the finger (predictive back) until it
 * is let go. The two home views slide with a horizontal swipe. Each screen
 * draws its own ground, so two never show through each other mid-move.
 */
@Composable
internal fun Screens(model: AppModel, ask: Ask) {
    var saved by rememberSaveable { mutableStateOf("tabs") }
    // The Inbox filters, kept here, outside the routes' transition: the first
    // screen is not composed while a full screen shows, and they outlive it.
    var unreadOnly by rememberSaveable { mutableStateOf(false) }
    var archivedOnly by rememberSaveable { mutableStateOf(false) }
    val views = rememberPagerState(pageCount = { View.entries.size })
    // The first screen keeps its place while a full screen shows over it (#66):
    // replaced by another route, its composition goes, and with it the lists'
    // rows and offsets, the search and the rest of what `rememberSaveable` holds.
    // Held by route, so they are there again when it comes back. Only the tabs:
    // a detail page is not asked to keep its place, and a conversation's would
    // be one entry per chat that never goes (#66 BN04, BN07).
    val kept = rememberSaveableStateHolder()
    val routes = remember { SeekableTransitionState(Route.restore(saved)) }
    val transition = rememberTransition(routes, label = "route")
    val scope = rememberCoroutineScope()
    val onView = { to: View ->
        scope.launch { views.animateScrollToPage(to.ordinal, animationSpec = Motion.change(Motion.MEDIUM)) }
        Unit
    }
    val go = { target: Route ->
        // The conversation already open (from a notification or a sheet) stays as it was
        // opened: from a policy request, Back still leads to that request.
        val open = routes.targetState
        val to = if (target is Route.Chat && target.about == null && open is Route.Chat && open.id == target.id) open else target
        // Voice mode is its conversation's: opening or closing it does not leave the conversation.
        val leaving = open.conversation?.takeIf { it != to.conversation }
        // Going anywhere drops a notification's conversation still to open:
        // it does not take the person away later, once it syncs.
        model.openedConversation.value = null
        saved = to.save()
        scope.launch {
            routes.animateTo(to)
            // A conversation's screen left, once it slid away: a draft with nothing sent goes.
            leaving?.let { model.left(it) }
        }
        Unit
    }

    // Back from a full screen: the screen follows the gesture, then goes
    // or comes back depending on where it was let go. Seeking makes the tabs
    // the target at once, so the handler stays on while the screen is still
    // shown (current), as it does while one is opening (target).
    val onFullScreen = routes.currentState != Route.Tabs || routes.targetState != Route.Tabs
    PredictiveBackHandler(enabled = onFullScreen) { progress ->
        val up = routes.currentState.up
        try {
            progress.collect { event -> routes.seekTo(event.progress, up) }
            saved = up.save()
            val leaving = routes.currentState
            routes.animateTo(up)
            if (leaving is Route.Chat) model.left(leaving.id)
        } catch (_: CancellationException) {
            routes.animateTo(routes.currentState)
        }
    }
    // A conversation the phone does not hold, once what it kept is read: a
    // draft whose saved owner was lost, or one forgotten or
    // cleared while open. Back to where it was opened from (the tabs, or its
    // policy request) rather than a blank screen.
    val showing = routes.targetState
    val missing = showing is Route.Chat && model.ready && model.conversations.none { it.id == showing.id }
    LaunchedEffect(missing) {
        if (missing && model.conversations.none { it.id == showing.id }) go(showing.up)
    }

    // A pairing link opened the app: to the pairing screen, which asks.
    val opened = model.openedLink.value
    LaunchedEffect(opened) { if (opened != null) go(Route.Pair) }

    // A notification tapped: to its conversation, once the phone holds it.
    // The phone keeps one conversation per id (a second host's Home of the
    // same name is left out, spec §4): it opens only if it is that host's.
    val notified = model.openedConversation.value
    val held = notified != null && model.conversations.any { it.id == notified.id && it.host == notified.host }
    LaunchedEffect(notified, held) {
        if (notified != null && held) go(Route.Chat(notified.id))
    }
    // A call made from the conversation shown: its view, over it, once. The person may leave it with the call on.
    val spoken = model.voice.active
    var called by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(spoken) {
        val call = spoken?.let { "${it.host}/${it.id}" }
        if (call == called) return@LaunchedEffect
        called = call
        val open = routes.targetState
        if (spoken != null && open is Route.Chat && open.id == spoken.id) go(Route.Voice(open.id, open.about))
    }
    // A decision reminder tapped: the first screen, where Needs you leads the conversations.
    val reminded = model.openedNeedsYou.value
    LaunchedEffect(reminded) {
        if (reminded != null) {
            go(Route.Tabs)
            model.openedNeedsYou.value = null
        }
    }

    // A conversation shown: its notification goes, from its own host.
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(showing) {
        if (showing is Route.Chat) {
            model.conversations.firstOrNull { it.id == showing.id }?.let { Notifier.cancel(context, it.host, it.id) }
        }
    }

    // Back from the agents: to the conversations. The settled page, so a
    // swipe half way does not change what Back does.
    BackHandler(enabled = !onFullScreen && views.settledPage != View.Conversations.ordinal) { onView(View.Conversations) }

    // The status bar's room is each screen's own: its top bar is glass that fills it (`GlassScaffold`).
    Column(Modifier.fillMaxSize().background(palette.bg)) {
        // A call left on: said over every other screen, whose top bar then leaves the status bar's room to it.
        val call = spoken?.takeIf { showing !is Route.Voice }?.let { key -> model.conversations.firstOrNull { it.host == key.host && it.id == key.id } }
        if (call != null) CallBar(
            model.agentLabel("${call.host}/${call.agent}"), model.voice.muted, { model.voice.seconds },
            open = { go(Route.Voice(call.id, (showing as? Route.Chat)?.takeIf { it.id == call.id }?.about)) }, end = model.voice::stop,
        )
        Box(Modifier.weight(1f).fillMaxWidth().then(if (call != null) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
        transition.AnimatedContent(transitionSpec = { routeMove(forward = targetState.depth > initialState.depth) }) { route ->
            val line = palette.line
            // A full screen's left edge is a hairline, so it reads crisply
            // over the tabs while it slides.
            val edge = if (route == Route.Tabs) Modifier else Modifier.drawBehind {
                drawRect(line, size = Size(1.dp.toPx(), size.height))
            }
            Box(Modifier.fillMaxSize().background(palette.bg).then(edge)) {
                val start = { agent: Agent -> go(Route.Chat(model.newConversation(agent))) }
                when (route) {
                    Route.Pair -> PairScreen(model, back = { go(Route.Tabs) }, done = {
                        // The pager is not laid out while pairing shows: set
                        // its page at once, which its next layout applies,
                        // rather than animate a pager that is not there.
                        views.requestScrollToPage(View.Agents.ordinal)
                        go(Route.Tabs)
                    })
                    is Route.ApprovalPage -> PolicyRequestScreen(model, route.key, back = { go(Route.Tabs) }, openChat = { go(Route.Chat(it, about = route.key)) }, ask = { agent ->
                        // Its own conversation, with the question in the field; else a new
                        // one with [agent], the one the link named when it was tapped.
                        val request = model.approvals[route.key]
                        val id = request?.let { model.askInConversation(it, askWhyQuestion(it)) }
                        if (request != null) go(if (id != null) Route.Chat(id, about = route.key) else Route.AskWhy(route.key, agent))
                    })
                    is Route.AskWhy -> {
                        val request = model.approvals[route.key]
                        val agent = model.agents.firstOrNull { it.address == route.agent }
                        // Once what the phone keeps is read: with no request or agent to ask (a
                        // screen restored later), back to the request's page, which says why.
                        val gone = model.ready && (request == null || agent == null)
                        LaunchedEffect(gone) { if (gone) go(route.up) }
                        if (request != null && agent != null) NewChatScreen(
                            model,
                            back = { go(route.up) },
                            opened = { go(Route.Chat(it, about = route.key)) },
                            startWith = agent.address,
                            initial = askWhyQuestion(request),
                        )
                    }
                    is Route.Chat -> ConversationScreen(model, route.id, back = { go(route.up) }, openVoice = { go(Route.VoiceTranscript(route.id, it, route.about)) })
                    is Route.Voice -> VoiceScreen(model, route.id, back = { go(route.up) })
                    is Route.VoiceTranscript -> VoiceTranscriptScreen(model, route.id, route.voice, back = { go(route.up) })
                    is Route.TeamWork -> TeamWorkScreen(model, back = { go(route.up) }, openAgent = { go(Route.AgentPage(it, fromWork = route)) })
                    Route.Settings -> SettingsScreen(model, back = { go(Route.Tabs) }, pair = { go(Route.Pair) }, ask = ask, openHost = { go(Route.HostPage(it, fromSettings = true)) })
                    Route.NewChat -> NewChatScreen(model, back = { go(Route.Tabs) }, opened = { go(Route.Chat(it)) })
                    is Route.AgentPage -> AgentScreen(model, route.address, back = { go(route.up) }, openChat = { go(Route.Chat(it)) }, start = start, openRoutines = { go(Route.RoutinesPage(route.address, fromAgent = true, inSandbox = route.inSandbox)) }, openModel = { go(Route.ModelPage(route.address, inSandbox = route.inSandbox)) }, openFeatures = { go(Route.FeaturePage(route.address, inSandbox = route.inSandbox)) })
                    is Route.FeaturePage -> FeatureProgressScreen(model, route.address, back = { go(route.up) })
                    is Route.RoutinesPage -> RoutinesScreen(model, route.address, back = { go(route.up) })
                    is Route.HostPage -> HostScreen(model, route.name, back = { go(route.up) }, openSandbox = { go(Route.SandboxPage(it)) })
                    is Route.ModelPage -> ModelScreen(model.models, route.address, model.connected(route.address.substringBefore('/')), back = { go(route.up) })
                    is Route.PolicyPage -> SandboxPolicyScreen(model, route.address, back = { go(route.up) })
                    is Route.SandboxPage -> SandboxScreen(
                        model,
                        route.address,
                        back = { go(Route.Tabs) },
                        openAgent = { go(Route.AgentPage(it.address, inSandbox = true)) },
                        openPolicy = { go(Route.PolicyPage(route.address)) },
                        openWork = { go(Route.TeamWork(route.address)) },
                        openChat = { go(Route.Chat(it)) },
                    )
                    is Route.CreateSandbox -> CreateSandboxScreen(
                        model,
                        route.host,
                        back = { go(Route.Tabs) },
                        created = {
                            // The departing screen may receive its result during the Back animation.
                            if (saved == route.save()) {
                                onView(View.Agents)
                                go(Route.SandboxPage(it))
                            }
                        },
                    )
                    Route.Tabs -> kept.SaveableStateProvider(route.save()) {
                        HomeShell(
                            model,
                            views,
                            unreadOnly = unreadOnly,
                            archivedOnly = archivedOnly,
                            onUnreadOnly = { unreadOnly = it },
                            onArchivedOnly = { archivedOnly = it },
                            onView = onView,
                            openChat = { go(Route.Chat(it)) },
                            openAgent = { go(Route.AgentPage(it)) },
                            openRoutines = { go(Route.RoutinesPage(it.address)) },
                            openSandbox = { go(Route.SandboxPage(it)) },
                            openApproval = { go(Route.ApprovalPage(it)) },
                            start = start,
                            settings = { go(Route.Settings) },
                            compose = { go(Route.NewChat) },
                            pair = { go(Route.Pair) },
                            createSandbox = { go(Route.CreateSandbox(it)) },
                            openHost = { go(Route.HostPage(it)) },
                            openWork = { go(Route.TeamWork()) },
                        )
                    }
                }
            }
        }
        NeedsYouSheet(model, openChat = { go(Route.Chat(it)) }, openApproval = { go(Route.ApprovalPage(it)) })
        // A task opened from any screen: its sheet over it.
        TaskSheet(model, openChat = { go(Route.Chat(it)) })
        }
    }
}

/**
 * A full screen arriving (forward) or leaving (back), one move played both
 * ways: the screen, opaque, slides in from the right edge over the tabs,
 * which drift a tenth of the width to the left under it; going back it
 * slides off to the right, uncovering them drifting back. Same distance,
 * same 250 ms, same pace, so opening and closing feel alike; linear, so a
 * finger can drag it, as the predictive back gesture does, with nothing
 * showing through.
 */
private fun routeMove(forward: Boolean): ContentTransform {
    val move = tween<IntOffset>(Motion.MEDIUM, easing = LinearEasing)
    return if (forward) {
        slideInHorizontally(move) { it } togetherWith slideOutHorizontally(move) { -it / 10 }
    } else {
        slideInHorizontally(move) { -it / 10 } togetherWith slideOutHorizontally(move) { it }
    }.apply { targetContentZIndex = if (forward) 1f else -1f }
}
