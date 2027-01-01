package com.dallas.lounge

import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.KeyEvent as AndroidKey
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** What the home screen asks the activity to do. */
interface HomeActions {
    fun launch(app: AppEntry)
    fun watchLive()
    fun openCableTv()
    fun watchChannel(channel: FavoriteChannel)
    fun resume(item: ContinueItem)
    fun openSettings()
    fun openAppInfo(pkg: String)
    fun installUpdate()
    fun checkForUpdates()
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    prefs: AppPrefs,
    resumeTick: Int,
    packageTick: Int,
    resumed: Boolean,
    update: UpdateState?,
    checkingUpdates: Boolean,
    actions: HomeActions,
) {
    val context = LocalContext.current
    val scroll = rememberScrollState()
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var prefsVersion by remember { mutableIntStateOf(0) }
    var showHidden by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<AppEntry?>(null) }
    var showNotices by remember { mutableStateOf(false) }
    // The app to put focus back on, and a counter so asking again for the same app still runs.
    var pendingFocus by remember { mutableStateOf<String?>(null) }
    var focusRequestId by remember { mutableIntStateOf(0) }
    fun focusApp(pkg: String?) {
        pendingFocus = pkg ?: return
        focusRequestId++
    }
    var focusedApp by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(packageTick) {
        val started = System.currentTimeMillis()
        apps = withContext(Dispatchers.IO) { loadApps(context) }
        android.util.Log.i("Lounge", "Loaded ${apps.size} apps in ${System.currentTimeMillis() - started} ms")
    }

    // Cable TV's favorites and Jellyfin's Continue Watching: read again when Cable TV says either changed,
    // and each minute while Lounge is on screen so what's-on and the progress bars stay current. Nothing
    // runs while another app is open.
    var favorites by remember { mutableStateOf<List<FavoriteChannel>>(emptyList()) }
    var resumeItems by remember { mutableStateOf<List<ContinueItem>>(emptyList()) }
    var lastChannel by remember { mutableStateOf<FavoriteChannel?>(null) }
    var favoritesTick by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { favoritesTick++ }
        }
        runCatching { context.contentResolver.registerContentObserver(Uri.parse("content://com.dallas.cabletv.favorites"), true, observer) }
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    LaunchedEffect(favoritesTick, resumed) {
        if (!resumed) return@LaunchedEffect
        // Each row loads on its own, so a slow answer for one (a Jellyfin server that's down, say)
        // never holds up the other.
        launch {
            while (true) {
                lastChannel = withContext(Dispatchers.IO) { loadLastChannel(context) }
                delay(60_000 - System.currentTimeMillis() % 60_000)
            }
        }
        launch {
            while (true) {
                favorites = withContext(Dispatchers.IO) { loadFavorites(context) }
                delay(60_000 - System.currentTimeMillis() % 60_000)
            }
        }
        while (true) {
            resumeItems = withContext(Dispatchers.IO) { loadContinue(context) }
            delay(60_000 - System.currentTimeMillis() % 60_000)
        }
    }

    val hidden = remember(prefsVersion) { prefs.hidden }
    val sorted = remember(apps, prefsVersion) { prefs.sort(apps.filter { it.packageName != CABLE_TV }) }
    val shown = if (showHidden) sorted else sorted.filter { it.packageName !in hidden }

    // Move mode: the picked-up app rides Left and Right through a working copy of the order, which is
    // saved only when OK drops it. Back puts everything back as it was.
    var moving by remember { mutableStateOf<String?>(null) }
    var moveOrder by remember { mutableStateOf<List<String>>(emptyList()) }
    val rowApps = if (moving == null) shown else {
        val byPackage = sorted.associateBy { it.packageName }
        moveOrder.mapNotNull { byPackage[it] }
            .filter { showHidden || it.packageName !in hidden || it.packageName == moving }
    }

    /** Swaps the moving app with its visible neighbour, so hidden apps keep their places. */
    fun stepMove(by: Int) {
        val pkg = moving ?: return
        val visible = rowApps.map { it.packageName }
        val i = visible.indexOf(pkg)
        val other = visible.getOrNull(i + by) ?: return
        val list = moveOrder.toMutableList()
        val a = list.indexOf(pkg)
        val b = list.indexOf(other)
        if (a < 0 || b < 0) return
        list[a] = other
        list[b] = pkg
        moveOrder = list
        focusApp(pkg)
    }

    fun dropMove() {
        prefs.order = moveOrder
        prefsVersion++
        focusApp(moving)
        moving = null
    }

    BackHandler(enabled = moving != null) {
        focusApp(moving)
        moving = null
    }

    val liveFocus = remember { FocusRequester() }
    val bellFocus = remember { FocusRequester() }
    val tileFocus = remember { mutableMapOf<String, FocusRequester>() }
    val firstChannelFocus = remember { FocusRequester() }
    val firstResumeFocus = remember { FocusRequester() }

    // Every return to Home puts focus back on Live TV. The window has to have focus first, and on a
    // cold start the card may not be laid out yet, so keep asking until it takes.
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    var liveFocused by remember { mutableStateOf(false) }
    LaunchedEffect(resumeTick, windowFocused) {
        if (!windowFocused) return@LaunchedEffect
        repeat(40) {
            runCatching { liveFocus.requestFocus() }
            delay(50)
            if (liveFocused) return@LaunchedEffect
        }
    }
    // Puts focus back on an app after the menu closes or the app changes place. A tile that moves can be
    // taken out of the row and put back, which drops its focus, so this runs after every step too.
    // The app menu keeps focus through its closing animation and then hands it to the row's first app,
    // so keep reclaiming it for a moment rather than asking once.
    LaunchedEffect(focusRequestId) {
        val pkg = pendingFocus ?: return@LaunchedEffect
        repeat(12) {
            if (focusedApp != pkg) runCatching { tileFocus[pkg]?.requestFocus() }
            delay(40)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Ambient()

        // Android TV scrolls every newly focused card to a favourite height, which made the whole page
        // bounce on each Left or Right. Only the rows (see Section) move the page up and down; sideways
        // scrolling inside a row keeps the usual behaviour.
        val sideways = LocalBringIntoViewSpec.current
        CompositionLocalProvider(LocalBehindMenu provides (menuFor != null || showNotices), LocalBringIntoViewSpec provides StayPut) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
        ) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides sideways) {
            Section(scroll, toTop = true) {
                // A spacer, not padding, so the rows' measured positions include it.
                Spacer(Modifier.height(20.dp))
                Row(Modifier.padding(horizontal = Gutter).height(46.dp), verticalAlignment = Alignment.CenterVertically) {
                    Clock(Modifier.weight(1f))
                    if (update != null) {
                        UpdatePill(update, onClick = actions::installUpdate)
                        Spacer(Modifier.width(12.dp))
                    }
                    RoundButton(Icons.Outlined.Refresh, "Check for updates", spinning = checkingUpdates, onClick = actions::checkForUpdates)
                    Spacer(Modifier.width(12.dp))
                    RoundButton(Icons.Outlined.Notifications, "Notifications", Modifier.focusRequester(bellFocus), onClick = { showNotices = true })
                    Spacer(Modifier.width(12.dp))
                    RoundButton(Icons.Outlined.Settings, "Settings", onClick = actions::openSettings)
                }

                Spacer(Modifier.height(16.dp))

                Row(Modifier.padding(horizontal = Gutter).fillMaxWidth().height(104.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    LiveCard(
                        lastChannel,
                        Modifier.weight(1.6f).fillMaxHeight().focusRequester(liveFocus).onFocusChanged { liveFocused = it.hasFocus },
                        onClick = actions::watchLive,
                    )
                    GuideCard(Modifier.weight(1f).fillMaxHeight(), onClick = actions::openCableTv)
                }
            }

            Spacer(Modifier.height(SectionGap))
            // The apps share the first screen with the header, so focusing them scrolls all the way up.
            Section(scroll, toTop = true) {
                if (moving == null) {
                    Text("YOUR APPS", style = Type.Section, color = Ink.Text3, modifier = Modifier.padding(horizontal = Gutter))
                } else {
                    Text(
                        "MOVING  ·  LEFT / RIGHT TO MOVE  ·  OK TO DROP  ·  BACK TO CANCEL",
                        style = Type.Section, color = Ink.Accent, modifier = Modifier.padding(horizontal = Gutter),
                    )
                }
                Spacer(Modifier.height(12.dp))

                Row(
                    Modifier
                        .fillMaxWidth()
                        // Entering the apps row always lands on the first app.
                        .focusProperties {
                            enter = { shown.firstOrNull()?.let { tileFocus[it.packageName] } ?: FocusRequester.Default }
                        }
                        .focusGroup()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = Gutter),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    rowApps.forEachIndexed { index, app ->
                        // Keyed by app, so the tile being moved keeps its focus as it changes place.
                        key(app.packageName) {
                            val isMoving = app.packageName == moving
                            AppTile(
                                app = app,
                                index = index,
                                dimmed = app.packageName in hidden,
                                moving = isMoving,
                                faded = moving != null && !isMoving,
                                modifier = Modifier.focusRequester(tileFocus.getOrPut(app.packageName) { FocusRequester() }),
                                onClick = { if (isMoving) dropMove() else if (moving == null) actions.launch(app) },
                                onMenu = { if (moving == null) menuFor = app },
                                onStep = ::stepMove,
                                onFocused = { has ->
                                    if (has) focusedApp = app.packageName
                                    else if (focusedApp == app.packageName) focusedApp = null
                                },
                            )
                        }
                    }
                    if (hidden.isNotEmpty()) {
                        HiddenToggle(count = hidden.size, showing = showHidden, onClick = { showHidden = !showHidden })
                    }
                }
            }

            if (resumeItems.isNotEmpty()) {
                Spacer(Modifier.height(SectionGap))
                Section(scroll) {
                    Text("CONTINUE WATCHING", style = Type.Section, color = Ink.Text3, modifier = Modifier.padding(horizontal = Gutter))
                    Spacer(Modifier.height(4.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .focusProperties { enter = { firstResumeFocus } }
                            .focusGroup()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = Gutter),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        resumeItems.forEachIndexed { i, item ->
                            ResumeCard(
                                item,
                                modifier = if (i == 0) Modifier.focusRequester(firstResumeFocus) else Modifier,
                                onClick = { actions.resume(item) },
                            )
                        }
                    }
                }
            }

            if (favorites.isNotEmpty()) {
                Spacer(Modifier.height(SectionGap))
                Section(scroll) {
                    Text("FAVORITE CHANNELS", style = Type.Section, color = Ink.Text3, modifier = Modifier.padding(horizontal = Gutter))
                    Spacer(Modifier.height(4.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            // Coming down from the cards above (or up from the apps) always lands on the first channel.
                            .focusProperties { enter = { firstChannelFocus } }
                            .focusGroup()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = Gutter),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        favorites.forEachIndexed { i, ch ->
                            ChannelCard(
                                ch,
                                modifier = if (i == 0) Modifier.focusRequester(firstChannelFocus) else Modifier,
                                onClick = { actions.watchChannel(ch) },
                            )
                        }
                    }
                }
            }

            // The page stops here: near the end, the highlight moves down the screen instead.
            Spacer(Modifier.height(28.dp))
        }
        }
        }

        AnimatedVisibility(
            visible = menuFor != null || showNotices,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
        ) {
            Box(Modifier.fillMaxSize().background(Color(0xB307080A)))
        }
        AnimatedVisibility(
            visible = menuFor != null,
            modifier = Modifier.align(Alignment.CenterEnd),
            enter = slideInHorizontally(tween(220)) { it },
            exit = slideOutHorizontally(tween(180)) { it },
        ) {
            val app = menuFor ?: return@AnimatedVisibility
            AppMenu(
                app = app,
                isHidden = app.packageName in hidden,
                canMove = shown.size > 1,
                onDismiss = { focusApp(app.packageName); menuFor = null },
                onMove = {
                    moveOrder = sorted.map { it.packageName }
                    moving = app.packageName
                    focusApp(app.packageName)
                    menuFor = null
                },
                onToggleHidden = {
                    prefs.hidden = if (app.packageName in hidden) hidden - app.packageName else hidden + app.packageName
                    prefsVersion++
                    menuFor = null
                    focusApp(if (showHidden || app.packageName in hidden) app.packageName else null)
                },
                onOpen = { menuFor = null; actions.launch(app) },
                onInfo = { menuFor = null; actions.openAppInfo(app.packageName) },
            )
        }
        AnimatedVisibility(
            visible = showNotices,
            modifier = Modifier.align(Alignment.CenterEnd),
            enter = slideInHorizontally(tween(220)) { it },
            exit = slideOutHorizontally(tween(180)) { it },
        ) {
            NoticePanel(prefs.noticeKey, onDismiss = { showNotices = false })
        }
        // Closing the panel leaves focus on the button that opened it.
        var noticesOpened by remember { mutableStateOf(false) }
        LaunchedEffect(showNotices) {
            if (showNotices) noticesOpened = true
            else if (noticesOpened) repeat(6) { runCatching { bellFocus.requestFocus() }; delay(40) }
        }
    }
}

/* ---------------------------------------------------------------- background */

/**
 * Two soft glows, amber and teal, behind everything. They hold still: animating full-screen gradients
 * made the whole screen redraw nonstop, which the TV couldn't do smoothly.
 */
@Composable
private fun Ambient() {
    // Its own offscreen layer, so the gradients are drawn once and then reused while cards animate.
    Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val w = size.width
        val h = size.height
        drawRect(Ink.Bg)
        drawRect(
            Brush.radialGradient(
                listOf(Ink.Accent.copy(alpha = 0.22f), Ink.Ember.copy(alpha = 0.06f), Color.Transparent),
                center = Offset(w * 0.80f, 0f),
                radius = w * 0.55f,
            )
        )
        drawRect(
            Brush.radialGradient(
                listOf(Ink.Teal.copy(alpha = 0.32f), Color.Transparent),
                center = Offset(w * 0.15f, h * 0.92f),
                radius = w * 0.60f,
            )
        )
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Ink.Bg.copy(alpha = 0.55f)), startY = h * 0.5f))
    }
}

/* ---------------------------------------------------------------- rows */

/** Turns off the automatic scroll to whatever has focus. */
@OptIn(ExperimentalFoundationApi::class)
private val StayPut = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
}

private val SectionGap = 22.dp // more than the 18 dp left above a focused row, so the one before is hidden

/**
 * A titled row that scrolls into position when focus enters it: its title lands just under the top
 * edge, or as close as the end of the page allows. [toTop] scrolls back to the very top instead.
 */
@Composable
private fun Section(scroll: ScrollState, toTop: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var top by remember { mutableIntStateOf(0) }
    var focused by remember { mutableStateOf(false) }
    val margin = with(LocalDensity.current) { 18.dp.roundToPx() }
    LaunchedEffect(focused, top) {
        if (!focused) return@LaunchedEffect
        scroll.animateScrollTo(if (toTop) 0 else (top - margin).coerceAtLeast(0))
    }
    Column(
        Modifier
            .onGloballyPositioned { top = it.positionInParent().y.roundToInt() }
            .onFocusChanged { focused = it.hasFocus },
        content = content,
    )
}

/* ---------------------------------------------------------------- clock */

/** The time and date on one line. */
@Composable
private fun Clock(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            delay(60_000 - System.currentTimeMillis() % 60_000)
        }
    }
    val is24 = DateFormat.is24HourFormat(context)
    val locale = Locale.getDefault()
    val time = SimpleDateFormat(if (is24) "H:mm" else "h:mm a", locale).format(now)
    val date = SimpleDateFormat("EEEE, MMMM d", locale).format(now)

    Row(modifier) {
        Text(time, style = Type.Clock, color = Ink.Text, modifier = Modifier.alignByBaseline())
        Spacer(Modifier.width(14.dp))
        Text(date, style = Type.Date, color = Ink.Text2, modifier = Modifier.alignByBaseline())
    }
}

/* ---------------------------------------------------------------- remote input */

/**
 * OK opens, holding OK or pressing Menu opens [onLongClick]. A release only counts when this
 * control also saw the press, so the release that follows a long press never fires the menu item
 * that just took focus.
 */
private fun Modifier.remoteClick(onClick: () -> Unit, onLongClick: (() -> Unit)? = null): Modifier = composed {
    val behindMenu = LocalBehindMenu.current
    var down by remember { mutableStateOf(false) }
    var longFired by remember { mutableStateOf(false) }
    onPreviewKeyEvent { e ->
        val key = e.nativeKeyEvent
        val ok = key.keyCode == AndroidKey.KEYCODE_DPAD_CENTER ||
            key.keyCode == AndroidKey.KEYCODE_ENTER ||
            key.keyCode == AndroidKey.KEYCODE_NUMPAD_ENTER
        when {
            ok && key.action == AndroidKey.ACTION_DOWN -> {
                if (key.repeatCount == 0) { down = true; longFired = false }
                else if (key.repeatCount == 1 && down && onLongClick != null) { longFired = true; onLongClick() }
                true
            }
            ok && key.action == AndroidKey.ACTION_UP -> {
                if (down && !longFired) onClick()
                down = false
                longFired = false
                true
            }
            key.keyCode == AndroidKey.KEYCODE_MENU && onLongClick != null -> {
                if (key.action == AndroidKey.ACTION_UP) onLongClick()
                true
            }
            else -> false
        }
    }.focusProperties { canFocus = !behindMenu }.focusable()
}

/** True for the home screen behind the app menu, so the remote cannot wander back there. */
private val LocalBehindMenu = compositionLocalOf { false }

/** Tracks focus and gives back an eased 0..1 value for drawing the focused state. */
@Composable
private fun Modifier.focusAmount(onChange: (Boolean) -> Unit): Modifier = onFocusChanged { onChange(it.isFocused) }

/* ---------------------------------------------------------------- hero cards */

/**
 * Watch Live TV. When Cable TV says which channel that is, the card shows what's on there, how far
 * in it is and what's next, with the channel's logo on the right.
 */
@Composable
private fun LiveCard(channel: FavoriteChannel?, modifier: Modifier, onClick: () -> Unit) {
    val context = LocalContext.current
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.035f else 1f, tween(180), label = "scale")
    val shape = RoundedCornerShape(18.dp)
    val logoUrl = channel?.logoUrl
    var logo by remember(logoUrl) { mutableStateOf(logoUrl?.let { Logos.cached(it) }) }
    LaunchedEffect(logoUrl) {
        if (logoUrl != null && logo == null) logo = withContext(Dispatchers.IO) { Logos.load(context, logoUrl) }
    }

    Box(
        modifier
            .scale(scale)
            .shadow(if (focused) 24.dp else 0.dp, shape, ambientColor = Ink.Accent, spotColor = Ink.Accent)
            .clip(shape)
            .background(Brush.linearGradient(listOf(Color(0xFFF7B23B), Ink.Ember, Color(0xFF7A1F3D)), start = Offset.Zero, end = Offset(900f, 320f)))
            .border(if (focused) 3.dp else 0.dp, if (focused) Ink.Focus else Color.Transparent, shape)
            .focusAmount { focused = it }
            .remoteClick(onClick)
    ) {
        val image = logo
        if (image == null) {
            // Broadcast rings, drifting off the right edge.
            Canvas(Modifier.fillMaxSize()) {
                val c = Offset(size.width * 0.86f, size.height * 0.5f)
                for (i in 1..4) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.16f - i * 0.03f),
                        radius = size.height * 0.26f * i,
                        center = c,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
                drawCircle(Color.White.copy(alpha = 0.9f), radius = size.height * 0.08f, center = c)
            }
        } else {
            // On a light plate, because many channel logos are dark.
            Box(
                Modifier.align(Alignment.CenterEnd).padding(end = 18.dp).size(96.dp, 68.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Color(0xEBFFFFFF)).padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(image, channel?.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        }

        if (channel == null) {
            Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Watch Live TV", style = Type.Hero, color = Color.White)
                    Spacer(Modifier.width(12.dp))
                    LiveBadge()
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PlayArrow, null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Pick up on your last channel", style = Type.Body, color = Color.White.copy(alpha = 0.88f))
                }
            }
        } else {
            val progress = channel.progress()
            Column(Modifier.align(Alignment.CenterStart).fillMaxWidth().padding(start = 22.dp, end = 134.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LiveBadge()
                    Spacer(Modifier.width(9.dp))
                    Text(
                        listOfNotNull(channel.number.takeIf { it > 0 }?.toString(), channel.name).joinToString("  ·  "),
                        style = Type.Label, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(5.dp))
                Text(channel.nowTitle ?: "Watch Live TV", style = Type.Title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                channel.nextTitle?.let {
                    Text("Next: $it", style = Type.Body, color = Color.White.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (progress != null) {
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x59000000))) {
                        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(Color.White))
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveBadge() {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Color(0x59000000)).padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).background(Ink.Live, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text("LIVE", style = Type.Badge, color = Color.White)
    }
}

/** Programme blocks for the guide drawing: each row's block widths, as fractions of the grid width. */
private val GuideRows = listOf(
    listOf(0.22f, 0.34f, 0.18f, 0.40f),
    listOf(0.30f, 0.16f, 0.38f, 0.30f),
    listOf(0.14f, 0.42f, 0.26f, 0.30f),
    listOf(0.36f, 0.24f, 0.20f, 0.36f),
)

/** Where "now" sits across the grid, and so which block in each row is on now. */
private const val GuideNow = 0.34f

/**
 * Cable TV's guide and on-demand, drawn as a little programme grid in teal and indigo with an amber
 * "now" line, to pair with the orange Live TV card.
 */
@Composable
private fun GuideCard(modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.035f else 1f, tween(180), label = "scale")
    val glow by animateFloatAsState(if (focused) 1f else 0f, tween(220), label = "glow")
    val shape = RoundedCornerShape(18.dp)
    val teal = Color(0xFF2BB3A6)

    Box(
        modifier
            .scale(scale)
            .shadow(if (focused) 28.dp else 0.dp, shape, ambientColor = teal, spotColor = teal)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF155E63), Color(0xFF1B3157), Color(0xFF2A1D4E)),
                    start = Offset.Zero, end = Offset(700f, 520f),
                )
            )
            .border(if (focused) 3.dp else 0.dp, if (focused) Ink.Focus else Color.Transparent, shape)
            .focusAmount { focused = it }
            .remoteClick(onClick)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val left = size.width * 0.62f
            val gridW = size.width * 0.52f
            val top = size.height * 0.20f
            val rowH = size.height * 0.12f
            val gap = size.height * 0.05f
            val radius = CornerRadius(rowH * 0.32f)
            val nowX = left + gridW * GuideNow

            GuideRows.forEachIndexed { r, blocks ->
                val y = top + r * (rowH + gap)
                var x = left
                blocks.forEach { width ->
                    val w = gridW * width
                    val onNow = nowX in x..(x + w)
                    val alpha = when {
                        onNow -> 0.30f + 0.12f * glow
                        x > nowX -> 0.10f
                        else -> 0.06f
                    }
                    drawRoundRect(
                        Color.White.copy(alpha = alpha),
                        topLeft = Offset(x + 2.dp.toPx(), y),
                        size = Size(w - 4.dp.toPx(), rowH),
                        cornerRadius = radius,
                    )
                    x += w
                }
            }

            val gridBottom = top + GuideRows.size * (rowH + gap) - gap
            drawLine(Ink.Accent, Offset(nowX, top - 6.dp.toPx()), Offset(nowX, gridBottom + 4.dp.toPx()), strokeWidth = 2.dp.toPx())
            drawCircle(Ink.Accent, radius = 4.dp.toPx(), center = Offset(nowX, top - 6.dp.toPx()))
        }

        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(0.45f to Color(0xCC0B1422), 0.80f to Color.Transparent)
            )
        )
        Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 20.dp)) {
            Text("Guide & On Demand", style = Type.Title, color = Ink.Text)
            Spacer(Modifier.height(3.dp))
            Text("What's on, and what's next", style = Type.Body, color = Ink.Text.copy(alpha = 0.78f))
        }
    }
}

/* ---------------------------------------------------------------- apps row */

private val Gutter = 56.dp
private val TileW = 172.dp
private val TileH = 96.75.dp

/**
 * One app. While [moving], the tile is lifted with an amber outline and arrows, Left and Right go to
 * [onStep] instead of moving focus, and Up and Down are held so the tile can't be dropped elsewhere.
 * [faded] tiles are the others while something is being moved.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppTile(
    app: AppEntry,
    index: Int,
    dimmed: Boolean,
    moving: Boolean,
    faded: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    onStep: (Int) -> Unit,
    onFocused: (Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (moving) 1.12f else if (focused) 1.09f else 1f, tween(160), label = "scale")
    val labelAlpha by animateFloatAsState(if (focused || moving) 1f else 0f, tween(160), label = "label")
    val fade by animateFloatAsState(if (faded) 0.45f else 1f, tween(200), label = "fade")
    val shape = RoundedCornerShape(14.dp)
    val outline = when {
        moving -> Ink.Accent
        focused -> Ink.Focus
        else -> Color.Transparent
    }

    // Keep the moving tile on screen as it travels along the row.
    val bring = remember { BringIntoViewRequester() }
    LaunchedEffect(index, moving) { if (moving) runCatching { bring.bringIntoView() } }

    val moveKeys = if (!moving) Modifier else Modifier.onPreviewKeyEvent { e ->
        val key = e.nativeKeyEvent
        when (key.keyCode) {
            AndroidKey.KEYCODE_DPAD_LEFT, AndroidKey.KEYCODE_DPAD_RIGHT -> {
                if (key.action == AndroidKey.ACTION_DOWN) onStep(if (key.keyCode == AndroidKey.KEYCODE_DPAD_LEFT) -1 else 1)
                true
            }
            AndroidKey.KEYCODE_DPAD_UP, AndroidKey.KEYCODE_DPAD_DOWN -> true
            else -> false
        }
    }

    Column(
        Modifier.width(TileW).alpha(fade).bringIntoViewRequester(bring),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(8.dp))
        Box(
            modifier
                .size(TileW, TileH)
                .scale(scale)
                .shadow(
                    if (moving) 26.dp else if (focused) 18.dp else 2.dp, shape,
                    ambientColor = if (moving) Ink.Accent else Color.Black,
                    spotColor = if (moving) Ink.Accent else Color.Black,
                )
                .clip(shape)
                .background(Ink.Surface2)
                .border(if (moving || focused) 3.dp else 0.dp, outline, shape)
                .alpha(if (dimmed) 0.4f else 1f)
                .focusAmount { focused = it ; onFocused(it) }
                .then(moveKeys)
                .remoteClick(onClick, onMenu),
            contentAlignment = Alignment.Center,
        ) {
            when {
                app.banner != null -> Image(app.banner, app.label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                app.icon != null -> Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(app.icon, null, modifier = Modifier.size(44.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(app.label, style = Type.Label, color = Ink.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                else -> Text(app.label, style = Type.Label, color = Ink.Text)
            }
            if (dimmed) {
                Text(
                    "HIDDEN", style = Type.Badge, color = Ink.Text,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                        .background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            if (moving) {
                MoveArrow(Icons.AutoMirrored.Filled.KeyboardArrowLeft, Modifier.align(Alignment.CenterStart).padding(start = 6.dp))
                MoveArrow(Icons.AutoMirrored.Filled.KeyboardArrowRight, Modifier.align(Alignment.CenterEnd).padding(end = 6.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            if (moving) "OK to drop here" else app.label,
            style = Type.Label, color = if (moving) Ink.Accent else Ink.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.alpha(labelAlpha)
        )
    }
}

@Composable
private fun MoveArrow(icon: ImageVector, modifier: Modifier) {
    Box(
        modifier.size(26.dp).background(Ink.Accent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = Ink.Bg, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun HiddenToggle(count: Int, showing: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(if (focused) Ink.Focus else Ink.Glass, tween(140), label = "bg")
    val fg = if (focused) Ink.Bg else Ink.Text2
    Column(Modifier.width(120.dp)) {
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .size(120.dp, TileH)
                .clip(RoundedCornerShape(14.dp))
                .background(bg)
                .focusAmount { focused = it }
                .remoteClick(onClick),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (showing) "Done" else "$count hidden", style = Type.Label, color = fg)
                Text(if (showing) "Hide them again" else "Show", style = Type.Body, color = fg.copy(alpha = 0.7f))
            }
        }
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, spinning: Boolean = false, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(if (focused) Ink.Focus else Ink.Glass, tween(140), label = "bg")
    val scale by animateFloatAsState(if (focused) 1.1f else 1f, tween(140), label = "scale")
    // Turns while an update check runs. Only composed while spinning, so it costs nothing otherwise.
    val turn = if (spinning) {
        rememberInfiniteTransition(label = "spin")
            .animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "turn").value
    } else 0f
    Box(
        modifier
            .size(42.dp)
            .scale(scale)
            .clip(CircleShape)
            .background(bg)
            .focusAmount { focused = it }
            .remoteClick(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (focused) Ink.Bg else Ink.Text, modifier = Modifier.size(22.dp).rotate(turn))
    }
}

/* ---------------------------------------------------------------- app menu */

@Composable
private fun AppMenu(
    app: AppEntry,
    isHidden: Boolean,
    canMove: Boolean,
    onDismiss: () -> Unit,
    onMove: () -> Unit,
    onToggleHidden: () -> Unit,
    onOpen: () -> Unit,
    onInfo: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val first = remember { FocusRequester() }
    LaunchedEffect(app.packageName) { delay(60); runCatching { first.requestFocus() } }

    Column(
        Modifier
            .fillMaxHeight()
            .width(340.dp)
            .background(Ink.Surface)
            .padding(32.dp)
            .focusGroup()
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp)).background(Ink.Surface2),
            contentAlignment = Alignment.Center,
        ) {
            when {
                app.banner != null -> Image(app.banner, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                app.icon != null -> Image(app.icon, null, modifier = Modifier.size(56.dp))
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(app.label, style = Type.Title, color = Ink.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(18.dp))

        MenuRow(Icons.Filled.PlayArrow, "Open", Modifier.focusRequester(first), onClick = onOpen)
        if (canMove) MenuRow(Icons.AutoMirrored.Filled.ArrowForward, "Move", onClick = onMove)
        MenuRow(null, if (isHidden) "Show on home" else "Hide from home", onClick = onToggleHidden)
        MenuRow(Icons.Filled.Info, "App info", onClick = onInfo)
    }
}

@Composable
private fun MenuRow(icon: ImageVector?, text: String, modifier: Modifier = Modifier, height: Dp = 46.dp, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(if (focused) Ink.Focus else Color.Transparent, tween(120), label = "bg")
    val fg = if (focused) Ink.Bg else Ink.Text
    Row(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .focusAmount { focused = it }
            .remoteClick(onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(30.dp)) {
            if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
        }
        Text(text, style = Type.Label, color = fg)
    }
    Spacer(Modifier.height(4.dp))
}

/* ---------------------------------------------------------------- notifications */

/** What Home Assistant needs to reach this TV, and a way to see what a message looks like. */
@Composable
internal fun NoticePanel(key: String, onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(60); runCatching { first.requestFocus() } }
    val address by produceState<String?>(null) { value = withContext(Dispatchers.IO) { homeNetworkAddress() } }
    var failed by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxHeight()
            .width(340.dp)
            .background(Ink.Surface)
            .padding(32.dp)
            .focusGroup()
    ) {
        Text("Notifications", style = Type.Title, color = Ink.Text)
        Spacer(Modifier.height(8.dp))
        Text(
            "Home Assistant can show messages on this TV, over any app. Give it this address and key.",
            style = Type.Body, color = Ink.Text2,
        )
        Spacer(Modifier.height(20.dp))
        Text("ADDRESS", style = Type.Section, color = Ink.Text3)
        Spacer(Modifier.height(4.dp))
        Text(address?.let { "$it:${NoticeServer.PORT}" } ?: "No network", style = Type.Title, color = Ink.Text)
        Spacer(Modifier.height(16.dp))
        Text("KEY", style = Type.Section, color = Ink.Text3)
        Spacer(Modifier.height(4.dp))
        // In fours, so it is easy to read across the room. The spaces are not part of it.
        Text(key.chunked(4).joinToString(" "), style = Type.Title, color = Ink.Text)
        Text("Type it without the spaces", style = Type.Label, color = Ink.Text3)
        Spacer(Modifier.height(20.dp))
        MenuRow(Icons.Outlined.Notifications, "Show a test message", Modifier.focusRequester(first)) {
            failed = !HomeButtonService.show(
                TvNotice("Test message", "Messages from Home Assistant look like this.", tag = "lounge-test"),
            )
        }
        if (failed) {
            Text(
                "Turn on the Lounge Home button service in Settings, Accessibility first.",
                style = Type.Body, color = Ink.Accent, modifier = Modifier.padding(horizontal = 14.dp),
            )
        }
    }
}

/** This TV's IPv4 address on the home network, or null when it isn't connected. */
private fun homeNetworkAddress(): String? = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .sortedBy { if (it.name.startsWith("eth") || it.name.startsWith("wlan")) 0 else 1 }
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
        ?.hostAddress
}.getOrNull()

/* ---------------------------------------------------------------- favorite channels */

private val ChannelW = 184.dp
private val ChannelH = 114.dp

/** A favorite channel: its logo, what's on now with a progress bar, and what's next once focused. */
@Composable
private fun ChannelCard(ch: FavoriteChannel, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val context = LocalContext.current
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, tween(160), label = "scale")
    val labelAlpha by animateFloatAsState(if (focused) 1f else 0f, tween(160), label = "label")
    val shape = RoundedCornerShape(14.dp)

    var logo by remember(ch.logoUrl) { mutableStateOf(ch.logoUrl?.let { Logos.cached(it) }) }
    LaunchedEffect(ch.logoUrl) {
        val url = ch.logoUrl ?: return@LaunchedEffect
        if (logo == null) logo = withContext(Dispatchers.IO) { Logos.load(context, url) }
    }
    val progress = ch.progress()

    Column(Modifier.width(ChannelW), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(8.dp))
        Box(
            modifier
                .size(ChannelW, ChannelH)
                .scale(scale)
                .shadow(if (focused) 18.dp else 2.dp, shape)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(Ink.Surface2, Ink.Surface)))
                .border(if (focused) 3.dp else 1.dp, if (focused) Ink.Focus else Ink.Glass, shape)
                .focusAmount { focused = it }
                .remoteClick(onClick),
        ) {
            Box(
                Modifier.fillMaxWidth().height(ChannelH - 36.dp).padding(start = 30.dp, end = 30.dp, top = 12.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                val image = logo
                if (image != null) {
                    Image(image, ch.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                } else {
                    Text(ch.name, style = Type.Title, color = Ink.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
            if (ch.number > 0) {
                Text("${ch.number}", style = Type.Badge, color = Ink.Text3, modifier = Modifier.padding(start = 9.dp, top = 8.dp))
            }
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(Color(0x59000000))
                    .padding(start = 11.dp, end = 11.dp, top = 6.dp, bottom = 8.dp)
            ) {
                Text(ch.nowTitle ?: ch.name, style = Type.Label, color = Ink.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (progress != null) {
                    Spacer(Modifier.height(5.dp))
                    Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x2EFFFFFF))) {
                        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(Ink.Accent))
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            // The card already shows the name when the guide has nothing, so don't say it twice.
            listOfNotNull(ch.name.takeIf { ch.nowTitle != null }, ch.nextTitle?.let { "Next: $it" }).joinToString("  ·  "),
            style = Type.Label, color = Ink.Text2, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.alpha(labelAlpha).padding(horizontal = 4.dp),
        )
    }
}

/* ---------------------------------------------------------------- continue watching */

private val ResumeW = 232.dp
private val ResumeH = 130.5.dp

/** A Jellyfin title to resume: its picture, title, episode, and how far through it you are. */
@Composable
private fun ResumeCard(item: ContinueItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val context = LocalContext.current
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.07f else 1f, tween(160), label = "scale")
    val labelAlpha by animateFloatAsState(if (focused) 1f else 0f, tween(160), label = "label")
    val shape = RoundedCornerShape(14.dp)

    var picture by remember(item.image) { mutableStateOf(item.image?.let { Logos.cached(it) }) }
    LaunchedEffect(item.image) {
        val url = item.image ?: return@LaunchedEffect
        if (picture == null) picture = withContext(Dispatchers.IO) { Logos.load(context, url) }
    }

    Column(Modifier.width(ResumeW), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(8.dp))
        Box(
            modifier
                .size(ResumeW, ResumeH)
                .scale(scale)
                .shadow(if (focused) 18.dp else 2.dp, shape)
                .clip(shape)
                .background(Brush.linearGradient(listOf(Color(0xFF2A1D4E), Ink.Surface2)))
                .border(if (focused) 3.dp else 0.dp, if (focused) Ink.Focus else Color.Transparent, shape)
                .focusAmount { focused = it }
                .remoteClick(onClick),
        ) {
            picture?.let { Image(it, item.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color(0xE6090B10))))
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp)) {
                Text(item.title, style = Type.Label, color = Ink.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (item.subtitle.isNotBlank()) {
                    Text(item.subtitle, style = Type.Body, color = Ink.Text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x40FFFFFF))) {
                    Box(Modifier.fillMaxWidth(item.progress.coerceIn(0.02f, 1f)).fillMaxHeight().background(Ink.Accent))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            item.minutesLeft?.let { "$it min left" } ?: "Resume",
            style = Type.Label, color = Ink.Text2, maxLines = 1,
            modifier = Modifier.alpha(labelAlpha),
        )
    }
}

/** "Update Cable TV", "Update Lounge" or "Update apps" next to Settings. OK downloads and installs them. */
@Composable
private fun UpdatePill(update: UpdateState, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(if (focused) Ink.Focus else Ink.Accent.copy(alpha = 0.18f), tween(140), label = "bg")
    val fg = if (focused) Ink.Bg else Ink.Accent
    Row(
        Modifier
            .height(42.dp)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, if (focused) Color.Transparent else Ink.Accent.copy(alpha = 0.5f), RoundedCornerShape(50))
            .focusAmount { focused = it }
            .remoteClick(onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(fg, CircleShape))
        Spacer(Modifier.width(10.dp))
        Text(update.status ?: update.label, style = Type.Label, color = fg)
    }
}
