package io.github.victorbonnet.enclos.ui

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import io.github.victorbonnet.enclos.Attachment
import io.github.victorbonnet.enclos.Attachments
import io.github.victorbonnet.enclos.AttachmentKey
import io.github.victorbonnet.enclos.FileState
import io.github.victorbonnet.enclos.Images
import io.github.victorbonnet.enclos.shareAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** A file opened from a message: in the image viewer, or else by its type. */
private data class Opened(val attachment: Attachment, val file: File, val asImage: Boolean)

/**
 * A message's files: an image drawn in the bubble, which opens full screen
 * with Share; HTML opens a page, other files open a document viewer, as
 * does an image the phone cannot decode. Each is fetched from the bridge
 * when it is first shown, or when tapped if [Attachments.fetchesItself]
 * says it waits: a large file on a metered network.
 */
@Composable
fun Files(host: String, attachments: List<Attachment>, states: Map<AttachmentKey, FileState>, fetch: (Attachment) -> Unit) {
    var opened by remember { mutableStateOf<Opened?>(null) }
    val metered = rememberMetered()
    opened?.let { (a, file, asImage) ->
        when {
            a.artefact -> ArtefactViewer(a, file) { opened = null }
            asImage -> Viewer(a, file) { opened = null }
            else -> FileViewer(a, file) { opened = null }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        attachments.forEach { a ->
            val state = states[AttachmentKey(host, a.id)]
            // Fetched when first shown, and again when the system cleared
            // the cache since it was here: each time the message is shown.
            // A large one waits for a tap on a metered network, so an agent
            // cannot make the phone pull megabytes over mobile data unasked;
            // it comes by itself once the phone is on an unmetered one.
            val itself = Attachments.fetchesItself(a.size, metered)
            LaunchedEffect(a.id, state, itself) {
                val gone = state is FileState.Ready && !withContext(Dispatchers.IO) { state.file.isFile }
                if (itself && (state == null || gone)) fetch(a)
            }
            if (a.image) {
                ImageFile(
                    a, state, itself, { fetch(a) },
                    openFile = { opened = Opened(a, it, asImage = false) },
                    stateOf = { states[AttachmentKey(host, a.id)] },
                ) { opened = Opened(a, it, asImage = true) }
            } else {
                OtherFile(a, state, itself, { fetch(a) }, { opened = Opened(a, it, asImage = false) }, stateOf = { states[AttachmentKey(host, a.id)] })
            }
        }
    }
}

/** An image file as the bubble found it: drawn, gone from the cache, or not something this phone decodes. */
private sealed interface Decoded {
    data class Drawn(val bitmap: Bitmap) : Decoded
    data object Missing : Decoded
    data object Undecodable : Decoded
}

@Composable
private fun ImageFile(
    a: Attachment,
    state: FileState?,
    itself: Boolean,
    retry: () -> Unit,
    openFile: (File) -> Unit,
    // Handed to the file line an undecodable image falls back to: a Download tapped there reads the state live.
    stateOf: () -> FileState?,
    open: (File) -> Unit,
) {
    val shape = Shapes.control
    when (state) {
        is FileState.Ready -> {
            val decoded by produceState<Decoded?>(null, state.file) {
                value = withContext(Dispatchers.IO) {
                    if (!state.file.isFile) Decoded.Missing
                    else runCatching { decodeAttachmentImage(state.file, 1080) }.getOrNull()?.let { Decoded.Drawn(it) } ?: Decoded.Undecodable
                }
            }
            when (val d = decoded) {
                // Decoding, or the file was cleared: a tap fetches it again.
                null, Decoded.Missing -> Placeholder("Opening the image", retry)
                // A corrupt file, a format this Android does not decode, or one too
                // large to draw: its line opens the document viewer, with its notice and Share.
                Decoded.Undecodable -> OtherFile(a, state, itself, retry, openFile, stateOf)
                is Decoded.Drawn -> Image(
                    d.bitmap.asImageBitmap(),
                    contentDescription = a.shownName,
                    contentScale = ContentScale.Fit,
                    // Its own shape within 1:3 and 3:1: a thin, tall image is
                    // drawn inside that box, never taller than three widths.
                    modifier = Modifier.fillMaxWidth().aspectRatio(Images.ratio(d.bitmap.width, d.bitmap.height))
                        .clip(shape).clickable(onClickLabel = "Open the image", role = Role.Image) { open(state.file) },
                )
            }
        }
        is FileState.Failed -> Placeholder("The image did not come: ${state.why}. Tap to try again.", retry)
        is FileState.Loading -> Placeholder("Loading the image · ${percent(state.done, state.size)}")
        null -> if (!itself) Placeholder("Image · ${size(a.size)} · tap to load it", retry) else Placeholder("Loading the image")
    }
}

@Composable
private fun Placeholder(text: String, onClick: (() -> Unit)? = null) {
    val p = palette
    Box(
        Modifier.fillMaxWidth().height(180.dp).clip(Shapes.control).background(p.bg)
            .border(1.dp, p.line, Shapes.control)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Type.meta, color = p.textFaint) }
}

/** A file's name and size. Opening it never starts the share sheet. */
@Composable
internal fun OtherFile(
    a: Attachment,
    state: FileState?,
    itself: Boolean,
    retry: () -> Unit,
    open: (File) -> Unit,
    // The file's state read live, for a Download tapped before the file came: the card may be gone by then.
    stateOf: () -> FileState? = { state },
) {
    val p = palette
    val offered = LocalDownloadsOffered.current
    val download = rememberCardDownload(a)
    // A page's Download asks first, with the same warning its reader shows: whatever opens
    // the saved page later may run the scripts it holds.
    var confirming by remember(a.id) { mutableStateOf(false) }
    fun startSave() {
        when (state) {
            is FileState.Ready -> if (state.file.isFile) {
                download.start(state.file)
            } else {
                download.startWhenFetched(stateOf, retry)
            }
            is FileState.Failed -> download.startWhenFetched(stateOf, retry)
            null -> download.startWhenFetched(stateOf, retry)
            is FileState.Loading -> {}
        }
    }

    Row(
        Modifier.fillMaxWidth().clip(Shapes.control).border(1.dp, p.line, Shapes.control),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f)
                .clickable(role = Role.Button) {
                    when (state) {
                        // Cleared by the system since: fetched again rather than opened missing.
                        is FileState.Ready -> if (state.file.isFile) open(state.file) else retry()
                        is FileState.Failed -> retry()
                        // A large file, not fetched until asked.
                        null -> retry()
                        is FileState.Loading -> {}
                    }
                }
                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = if (offered) 4.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Glyph(Glyphs.compose, p.accent, size = 18.dp)
            Column(Modifier.weight(1f)) {
                Text(a.shownName, style = Type.small, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        download.saving -> "Saving…"
                        state is FileState.Loading -> "${size(a.size)} · ${percent(state.done, state.size)}"
                        state is FileState.Failed -> "Did not come: ${state.why}. Tap to try again."
                        state is FileState.Ready -> "${size(a.size)} · ${if (a.artefact) "open page" else "tap to open"}"
                        else -> if (!itself) "${size(a.size)} · tap to load it" else size(a.size)
                    },
                    style = Type.meta,
                    color = p.textFaint,
                )
            }
        }
        if (offered) {
            val canTap = download.enabled && state !is FileState.Loading
            Box(
                Modifier.heightIn(min = 48.dp).clip(Shapes.control)
                    .clickable(enabled = canTap, role = Role.Button) {
                        if (a.artefact) confirming = true else startSave()
                    }
                    .semantics { contentDescription = download.actionLabel }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    download.label,
                    style = Type.label,
                    color = if (canTap) p.accent else p.textFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    if (confirming) SavePageFileConfirmation(
        save = {
            confirming = false
            startSave()
        },
        dismiss = { confirming = false },
    )
}

/**
 * Whether the network the phone sends on is metered (mobile data, a
 * hotspot), as Android says, followed as it changes. Through a VPN such as
 * Tailscale, Android counts the VPN as metered when the network under it
 * is. With no network, or before Android answers, it counts as metered:
 * a large file then waits for a tap rather than coming unasked.
 */
@Composable
internal fun rememberMetered(): Boolean {
    val context = LocalContext.current
    val connectivity = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
    var metered by remember { mutableStateOf(connectivity?.isActiveNetworkMetered ?: true) }
    DisposableEffect(connectivity) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                metered = !unmetered(capabilities)
            }

            override fun onLost(network: Network) {
                metered = true
            }
        }
        connectivity?.registerDefaultNetworkCallback(callback)
        onDispose { connectivity?.unregisterNetworkCallback(callback) }
    }
    return metered
}

/** Whether Android counts a network as unmetered, also for now only (a 5G plan without a cap, from Android 11). */
private fun unmetered(capabilities: NetworkCapabilities): Boolean =
    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED))

/** The viewer's ground: near black in both themes, as photo viewers have it, so the image is the only colour. */
private val ViewerGround = Color(0xFF0B0C0B)
private val ViewerText = Color(0xFFF2F2EF)

/**
 * An image, full screen on near black, edge to edge: Back, its name and
 * Share float over it on a shade, and a tap on the image hides or shows
 * them. Pinch to zoom (up to 6×) around the fingers, drag to move while
 * zoomed, double-tap to zoom on a point or back to the whole image.
 */
@Composable
internal fun Viewer(a: Attachment, file: File, preview: Bitmap? = null, close: () -> Unit) {
    val context = LocalContext.current
    val download = rememberDownload(a)
    // Decoded larger than in the bubble, to stay sharp when zoomed.
    val bitmap by produceState(preview, file) { value = decodeAttachmentImage(file, 4096) ?: preview }
    var chrome by remember { mutableStateOf(true) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // The dialog's own window: light status bar icons over the dark ground.
        val view = LocalView.current
        LaunchedEffect(view) {
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
                WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = false
            }
        }
        Box(Modifier.fillMaxSize().background(ViewerGround)) {
            bitmap?.let { Zoomable(it, a.shownName, exit = close.takeIf { preview != null }) { chrome = !chrome } }
            AnimatedVisibility(
                chrome,
                enter = fadeIn(Motion.enter(Motion.SHORT)),
                exit = fadeOut(Motion.exit()),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Row(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent)))
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .height(64.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(Glyphs.back, "Back", close, tint = ViewerText)
                    Text(a.shownName, style = Type.small, color = ViewerText.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Box(
                        Modifier.height(48.dp).clip(Shapes.control).clickable(onClickLabel = "Share the image", role = Role.Button) { shareAttachment(context, a, file) }
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("Share", style = Type.label, color = ViewerText) }
                    if (LocalDownloadsOffered.current) {
                        val canSave = download.enabled
                        Box(
                            Modifier.height(48.dp).clip(Shapes.control)
                                .clickable(enabled = canSave, role = Role.Button) { download.start(file) }
                                .semantics { contentDescription = download.actionLabel }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(download.label, style = Type.label, color = if (canSave) ViewerText else ViewerText.copy(alpha = 0.45f)) }
                    }
                }
            }
        }
    }
}

/**
 * [bitmap] fitted to the screen, zoomable: pinch between 1× and 6×, keeping
 * the point between the fingers where it is; drag while zoomed, the image's
 * edges held at the screen's; double-tap zooms 2.5× on that point, or back.
 */
@Composable
private fun Zoomable(bitmap: Bitmap, description: String, exit: (() -> Unit)?, onTap: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val scope = rememberCoroutineScope()
    val center = { Offset(box.width / 2f, box.height / 2f) }
    // How far the image may move at scale s: by how much it overflows the screen, halved.
    val clamp = { o: Offset, s: Float ->
        val ratio = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
        val (w, h) = if (box.height == 0 || box.width.toFloat() / box.height > ratio) {
            box.height * ratio to box.height.toFloat()
        } else {
            box.width.toFloat() to box.width / ratio
        }
        val x = ((w * s - box.width) / 2).coerceAtLeast(0f)
        val y = ((h * s - box.height) / 2).coerceAtLeast(0f)
        Offset(o.x.coerceIn(-x, x), o.y.coerceIn(-y, y))
    }
    val animateTo = { s: Float, o: Offset ->
        val s0 = scale
        val o0 = offset
        scope.launch {
            animate(0f, 1f, animationSpec = Motion.change(Motion.MEDIUM)) { v, _ ->
                scale = s0 + (s - s0) * v
                offset = o0 + (o - o0) * v
            }
        }
        Unit
    }
    Box(
        Modifier.fillMaxSize()
            .onSizeChanged { box = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { at ->
                        if (scale > 1.01f) {
                            animateTo(1f, Offset.Zero)
                        } else {
                            val s = 2.5f
                            animateTo(s, clamp((center() - at) * (s - 1), s))
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val s = (scale * zoom).coerceIn(1f, 6f)
                    // The point under the fingers stays under them.
                    val from = centroid - center()
                    offset = clamp(from - (from - offset) * (s / scale) + pan, s)
                    scale = s
                }
            },
    ) {
        Image(
            bitmap.asImageBitmap(),
            contentDescription = description,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }.then(if (exit == null) Modifier else Modifier.semantics {
                stateDescription = "Zoom ${(scale * 100).roundToInt()}%"
                customActions = listOf(
                    if (scale > 1.01f) CustomAccessibilityAction("Reset zoom") {
                        animateTo(1f, Offset.Zero)
                        true
                    } else CustomAccessibilityAction("Zoom in") {
                        animateTo(2.5f, Offset.Zero)
                        true
                    },
                    CustomAccessibilityAction("Exit full screen") {
                        exit()
                        true
                    },
                )
            }),
        )
    }
}

/**
 * The image at [file], off the main thread: at most [longest] pixels on its
 * longest side and [Images.MOST_BYTES] in memory, whatever the file says
 * ([Images.sampleSize]); null when Android cannot decode it, or it would
 * still be too large to draw.
 */
internal suspend fun decodeAttachmentImage(file: File, longest: Int): Bitmap? = withContext(Dispatchers.IO) {
    try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
        val sample = Images.sampleSize(bounds.outWidth, bounds.outHeight, longest)
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        if (bitmap != null && !Images.drawable(bitmap.allocationByteCount.toLong())) {
            bitmap.recycle()
            null
        } else {
            bitmap
        }
    } catch (e: OutOfMemoryError) {
        null
    }
}

private fun percent(done: Long, size: Long) = if (size > 0) "${(done * 100 / size).coerceIn(0, 100)} %" else "…"

/** `1.9 MB`, `320 KB`. */
fun size(bytes: Long): String = when {
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000 -> "${bytes / 1_000} KB"
    else -> "$bytes B"
}
