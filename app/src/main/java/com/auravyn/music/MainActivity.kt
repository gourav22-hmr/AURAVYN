package com.auravyn.music

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.auravyn.music.audio.BassHapticEngine
import com.auravyn.music.audio.CleanDolbyAudioEngine
import com.auravyn.music.auth.EncryptedSessionStore
import com.auravyn.music.auth.YtMusicAuthWebView
import com.auravyn.music.data.SearchHistoryStore
import com.auravyn.music.innertube.InnerTubeClient
import com.auravyn.music.innertube.YtTrack
import com.auravyn.music.queue.SmartVibeQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

enum class AuravynTheme(
    val label: String,
    val bg: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val accent: Color,
    val accentText: Color,
    val text: Color,
    val textMuted: Color,
    val isMono: Boolean = false
) {
    LIGHT(
        "Light",
        Color(0xFFFFFFFF),
        Color(0xFFF2F2F7),
        Color(0xFFE5E5EA),
        Color(0xFFFA2D48),
        Color(0xFFFFFFFF),
        Color(0xFF111111),
        Color(0xFF6B6B72)
    ),
    DARK(
        "Dark",
        Color(0xFF090A0D),
        Color(0xFF15161B),
        Color(0xFF22242C),
        Color(0xFFFA2D48),
        Color(0xFFFFFFFF),
        Color(0xFFFFFFFF),
        Color(0xFF9A9CA6)
    ),
    CYBERPUNK(
        "Cyber",
        Color(0xFF060E09),
        Color(0xFF101D15),
        Color(0xFF172B1F),
        Color(0xFFC6F432),
        Color(0xFF060E09),
        Color(0xFFF4FBE9),
        Color(0xFF8CA58A)
    ),
    NOTHING(
        "Nothing",
        Color(0xFF000000),
        Color(0xFF101010),
        Color(0xFF1C1C1C),
        Color(0xFFD71921),
        Color(0xFFFFFFFF),
        Color(0xFFF2F2F2),
        Color(0xFF888888),
        isMono = true
    ),
}

enum class AuravynTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    REELS("Reels", Icons.Rounded.PlayCircle),
    EQ("EQ", Icons.Rounded.GraphicEq),
    LIBRARY("Library", Icons.Rounded.LibraryMusic),
    SEARCH("Search", Icons.Rounded.Search),
}

private val EQ_LABELS = listOf("60Hz", "150Hz", "400Hz", "1kHz", "2.4kHz", "6kHz", "12kHz", "16kHz")

class MainActivity : ComponentActivity() {
    private var dolbyEngine: CleanDolbyAudioEngine? = null
    private var hapticEngine: BassHapticEngine? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        requestHighestRefreshRate()

        val historyStore = SearchHistoryStore(this)
        val sessionStore = EncryptedSessionStore(this)

        // Attach distortion-free EQ to global mix session 0 when OEM permits
        dolbyEngine = runCatching { CleanDolbyAudioEngine(0) }.getOrNull()

        setContent {
            val ctx = LocalContext.current
            val scope = rememberCoroutineScope()

            var activeTheme by remember { mutableStateOf(AuravynTheme.CYBERPUNK) }
            var activeTab by remember { mutableStateOf(AuravynTab.HOME) }
            var showYtLogin by remember { mutableStateOf(false) }
            var sessionCookies by remember { mutableStateOf(sessionStore.getCookies()) }

            var homeTracks by remember { mutableStateOf<List<YtTrack>>(emptyList()) }
            var reelsTracks by remember { mutableStateOf<List<YtTrack>>(emptyList()) }
            var searchResults by remember { mutableStateOf<List<YtTrack>>(emptyList()) }
            var likedTracks by remember { mutableStateOf<List<YtTrack>>(emptyList()) }
            var loading by remember { mutableStateOf(false) }
            var query by remember { mutableStateOf("") }
            var history by remember { mutableStateOf(historyStore.getHistory()) }

            var currentTrack by remember { mutableStateOf<YtTrack?>(null) }
            var showPlayerSheet by remember { mutableStateOf(false) }
            var playerSubView by remember { mutableStateOf("AUDIO") } // AUDIO | LYRICS | QUEUE
            var isPlaying by remember { mutableStateOf(false) }

            val eqGains = remember { mutableStateListOf(1.5f, 1.0f, 0f, 0f, 0.5f, 1.5f, 2.0f, 1.5f) }
            var bassHapticsEnabled by remember { mutableStateOf(false) }

            val audioPermLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) {
                    bassHapticsEnabled = true
                    hapticEngine?.release()
                    hapticEngine = runCatching { BassHapticEngine(ctx, 0) }.getOrNull()
                } else {
                    bassHapticsEnabled = false
                }
            }

            // Load real YouTube Music home & reels recommendations on launch (works without login!)
            LaunchedEffect(sessionCookies) {
                loading = true
                homeTracks = SmartVibeQueue.filterYtTracks(
                    runCatching { InnerTubeClient.getHomeRecommendations(sessionCookies) }.getOrDefault(emptyList())
                )
                reelsTracks = SmartVibeQueue.filterYtTracks(
                    runCatching { InnerTubeClient.getReelsFeed(sessionCookies) }.getOrDefault(emptyList())
                )
                loading = false
            }

            val fontFamily = if (activeTheme.isMono) FontFamily.Monospace else FontFamily.SansSerif
            val activeQueue = remember(currentTrack, homeTracks, searchResults) {
                val pool = (searchResults + homeTracks + reelsTracks).distinctBy { it.videoId }
                SmartVibeQueue.filterYtTracks(pool, currentTrack)
            }

            val onPlayTrack: (YtTrack) -> Unit = { track ->
                currentTrack = track
                isPlaying = true
                showPlayerSheet = true
                playerSubView = "AUDIO"
            }

            val onToggleLike: (YtTrack) -> Unit = { track ->
                likedTracks = if (likedTracks.any { it.videoId == track.videoId }) {
                    likedTracks.filterNot { it.videoId == track.videoId }
                } else {
                    listOf(track) + likedTracks
                }
            }

            val runYtSearch: (String) -> Unit = { term ->
                val clean = term.trim()
                if (clean.isNotEmpty()) {
                    historyStore.add(clean)
                    history = historyStore.getHistory()
                    scope.launch {
                        loading = true
                        searchResults = SmartVibeQueue.filterYtTracks(
                            runCatching { InnerTubeClient.searchSongs(clean, sessionCookies) }.getOrDefault(emptyList())
                        )
                        loading = false
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(activeTheme.bg)
            ) {
                if (showYtLogin) {
                    YtMusicAuthWebView(
                        onCookiesCaptured = { c ->
                            sessionStore.saveCookies(c)
                            sessionCookies = c
                            showYtLogin = false
                        },
                        onClose = { showYtLogin = false }
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .padding(bottom = if (currentTrack != null && !showPlayerSheet) 152.dp else 88.dp)
                    ) {
                        when (activeTab) {
                            AuravynTab.HOME -> HomeScreen(
                                theme = activeTheme,
                                fontFamily = fontFamily,
                                tracks = homeTracks,
                                loading = loading,
                                isSignedIn = sessionCookies != null,
                                likedIds = likedTracks.map { it.videoId }.toSet(),
                                onThemeSelect = { activeTheme = it },
                                onSignInClick = { showYtLogin = true },
                                onTrackClick = onPlayTrack,
                                onToggleLike = onToggleLike
                            )

                            AuravynTab.REELS -> ReelsScreen(
                                theme = activeTheme,
                                fontFamily = fontFamily,
                                tracks = reelsTracks,
                                likedIds = likedTracks.map { it.videoId }.toSet(),
                                onPlay = onPlayTrack,
                                onToggleLike = onToggleLike
                            )

                            AuravynTab.EQ -> EqScreen(
                                theme = activeTheme,
                                fontFamily = fontFamily,
                                gains = eqGains,
                                bassHapticsEnabled = bassHapticsEnabled,
                                onGainChange = { idx, value ->
                                    eqGains[idx] = value.coerceIn(-6f, 6f)
                                    dolbyEngine?.applyGains(eqGains.toFloatArray())
                                },
                                onReset = {
                                    for (i in eqGains.indices) eqGains[i] = 0f
                                    dolbyEngine?.applyGains(eqGains.toFloatArray())
                                },
                                onToggleHaptics = { wantOn ->
                                    if (wantOn) {
                                        val hasPerm = ContextCompat.checkSelfPermission(
                                            ctx, Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (hasPerm) {
                                            bassHapticsEnabled = true
                                            hapticEngine?.release()
                                            hapticEngine = runCatching { BassHapticEngine(ctx, 0) }.getOrNull()
                                        } else {
                                            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    } else {
                                        bassHapticsEnabled = false
                                        hapticEngine?.enabled = false
                                        hapticEngine?.release()
                                        hapticEngine = null
                                    }
                                }
                            )

                            AuravynTab.LIBRARY -> LibraryScreen(
                                theme = activeTheme,
                                fontFamily = fontFamily,
                                likedTracks = likedTracks,
                                historyCount = history.size,
                                isSignedIn = sessionCookies != null,
                                onSignInClick = { showYtLogin = true },
                                onSignOutClick = {
                                    sessionStore.clear()
                                    sessionCookies = null
                                },
                                onTrackClick = onPlayTrack,
                                onToggleLike = onToggleLike
                            )

                            AuravynTab.SEARCH -> SearchScreen(
                                theme = activeTheme,
                                fontFamily = fontFamily,
                                query = query,
                                onQueryChange = { query = it },
                                onSearch = { runYtSearch(query) },
                                history = history,
                                onHistoryClick = { term ->
                                    query = term
                                    runYtSearch(term)
                                },
                                onClearHistory = {
                                    historyStore.clear()
                                    history = emptyList()
                                },
                                results = searchResults,
                                loading = loading,
                                likedIds = likedTracks.map { it.videoId }.toSet(),
                                onTrackClick = onPlayTrack,
                                onToggleLike = onToggleLike
                            )
                        }
                    }

                    // Mini-player strip when a song is selected and full player is collapsed
                    if (currentTrack != null && !showPlayerSheet) {
                        MiniPlayerBar(
                            theme = activeTheme,
                            fontFamily = fontFamily,
                            track = currentTrack!!,
                            isPlaying = isPlaying,
                            onExpand = { showPlayerSheet = true },
                            onTogglePlay = { isPlaying = !isPlaying },
                            onNext = {
                                activeQueue.firstOrNull()?.let(onPlayTrack)
                            },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(horizontal = 14.dp, vertical = 84.dp)
                        )
                    }

                    // Floating bottom bar (Home, Reels, EQ, Library + detached Search orb)
                    FloatingBottomBar(
                        theme = activeTheme,
                        fontFamily = fontFamily,
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    )

                    // Full-screen Now Playing overlay (NO 4K / Card / Loop buttons)
                    if (showPlayerSheet && currentTrack != null) {
                        NowPlayingOverlay(
                            theme = activeTheme,
                            fontFamily = fontFamily,
                            track = currentTrack!!,
                            isPlaying = isPlaying,
                            isLiked = likedTracks.any { it.videoId == currentTrack!!.videoId },
                            subView = playerSubView,
                            queue = activeQueue,
                            onChangeSubView = { playerSubView = it },
                            onClose = { showPlayerSheet = false },
                            onTogglePlay = { isPlaying = !isPlaying },
                            onToggleLike = { onToggleLike(currentTrack!!) },
                            onPlayQueueItem = onPlayTrack,
                            onPrev = {
                                activeQueue.lastOrNull()?.let(onPlayTrack)
                            },
                            onNext = {
                                activeQueue.firstOrNull()?.let(onPlayTrack)
                            },
                            onOpenExternal = {
                                val intent = Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://music.youtube.com/watch?v=${currentTrack!!.videoId}")
                                )
                                startActivity(intent)
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        dolbyEngine?.release()
        hapticEngine?.release()
    }

    private fun requestHighestRefreshRate() {
        val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else null
        val bestMode = currentDisplay?.supportedModes?.maxByOrNull { it.refreshRate } ?: return
        val params: WindowManager.LayoutParams = window.attributes
        params.preferredDisplayModeId = bestMode.modeId
        window.attributes = params
    }
}

@Composable
private fun HomeScreen(
    theme: AuravynTheme,
    fontFamily: FontFamily,
    tracks: List<YtTrack>,
    loading: Boolean,
    isSignedIn: Boolean,
    likedIds: Set<String>,
    onThemeSelect: (AuravynTheme) -> Unit,
    onSignInClick: () -> Unit,
    onTrackClick: (YtTrack) -> Unit,
    onToggleLike: (YtTrack) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    "AURAVYN",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = fontFamily,
                    color = theme.accent,
                    letterSpacing = 3.sp
                )
                Text(
                    "Listen Now",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = fontFamily,
                    color = theme.text
                )
            }
            Surface(
                color = if (isSignedIn) theme.accent.copy(alpha = 0.18f) else theme.surface,
                shape = RoundedCornerShape(50),
                modifier = Modifier.clickable { onSignInClick() }
            ) {
                Text(
                    if (isSignedIn) "YT Linked" else "Sign In",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = fontFamily,
                    color = theme.accent,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }

        // 4 Theme Switcher
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(AuravynTheme.entries) { t ->
                val selected = t == theme
                Surface(
                    color = if (selected) theme.accent else theme.surface,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.clickable { onThemeSelect(t) }
                ) {
                    Text(
                        t.label,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = fontFamily,
                        color = if (selected) theme.accentText else theme.text,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }

        if (loading) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                color = theme.accent,
                trackColor = theme.surface
            )
        }

        if (!loading && tracks.isEmpty()) {
            Surface(
                color = theme.surface,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "No tracks loaded yet. Check internet or tap Sign In for personalized YouTube Music picks.",
                    color = theme.textMuted,
                    fontFamily = fontFamily,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(18.dp)
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(tracks, key = { it.videoId }) { track ->
                    TrackRow(
                        theme = theme,
                        fontFamily = fontFamily,
                        track = track,
                        isLiked = track.videoId in likedIds,
                        onClick = { onTrackClick(track) },
                        onToggleLike = { onToggleLike(track) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ReelsScreen(
    theme: AuravynTheme,
    fontFamily: FontFamily,
    tracks: List<YtTrack>,
    likedIds: Set<String>,
    onPlay: (YtTrack) -> Unit,
    onToggleLike: (YtTrack) -> Unit
) {
    if (tracks.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Loading YouTube Music Reels...", color = theme.textMuted, fontFamily = fontFamily)
        }
        return
    }
    val pagerState = rememberPagerState(pageCount = { tracks.size })
    VerticalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
        val track = tracks[page]
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(theme.surfaceAlt, theme.bg)
                    )
                )
                .padding(24.dp)
        ) {
            // Clean centered grab bar only (no 4K / Card / Loop buttons)
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp)
                    .size(width = 42.dp, height = 4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(theme.text.copy(alpha = 0.28f))
            )

            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                NetworkArtwork(
                    url = track.thumbnailUrl,
                    fallbackColor = theme.surface,
                    accent = theme.accent,
                    modifier = Modifier
                        .size(270.dp)
                        .clip(RoundedCornerShape(26.dp))
                )
                Text(
                    track.title,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = fontFamily,
                    color = theme.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    track.artist,
                    fontSize = 15.sp,
                    fontFamily = fontFamily,
                    color = theme.textMuted
                )
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Button(
                        onClick = { onPlay(track) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accent,
                            contentColor = theme.accentText
                        ),
                        shape = RoundedCornerShape(50)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Play Full Song", fontWeight = FontWeight.Bold, fontFamily = fontFamily)
                    }
                    IconButton(
                        onClick = { onToggleLike(track) },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(theme.surface)
                    ) {
                        Icon(
                            if (track.videoId in likedIds) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                            contentDescription = "Like",
                            tint = if (track.videoId in likedIds) theme.accent else theme.text
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchScreen(
    theme: AuravynTheme,
    fontFamily: FontFamily,
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    history: List<String>,
    onHistoryClick: (String) -> Unit,
    onClearHistory: () -> Unit,
    results: List<YtTrack>,
    loading: Boolean,
    likedIds: Set<String>,
    onTrackClick: (YtTrack) -> Unit,
    onToggleLike: (YtTrack) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Text(
            "Search",
            fontSize = 28.sp,
            fontWeight = FontWeight.Black,
            fontFamily = fontFamily,
            color = theme.text
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text("Search YouTube Music songs...", fontFamily = fontFamily, color = theme.textMuted) },
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = theme.accent,
                    unfocusedBorderColor = theme.surfaceAlt,
                    focusedTextColor = theme.text,
                    unfocusedTextColor = theme.text,
                    cursorColor = theme.accent
                ),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = onSearch,
                colors = ButtonDefaults.buttonColors(
                    containerColor = theme.accent,
                    contentColor = theme.accentText
                ),
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 15.dp)
            ) {
                Icon(Icons.Rounded.Search, contentDescription = "Search")
            }
        }

        if (history.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Recent (${history.size}/10)",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = fontFamily,
                    color = theme.textMuted
                )
                Text(
                    "Clear",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = fontFamily,
                    color = theme.accent,
                    modifier = Modifier.clickable { onClearHistory() }
                )
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(history) { term ->
                    Surface(
                        color = theme.surface,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.clickable { onHistoryClick(term) }
                    ) {
                        Text(
                            term,
                            fontSize = 11.sp,
                            fontFamily = fontFamily,
                            color = theme.text,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        if (loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
        }

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            items(results, key = { it.videoId }) { track ->
                TrackRow(
                    theme = theme,
                    fontFamily = fontFamily,
                    track = track,
                    isLiked = track.videoId in likedIds,
                    onClick = { onTrackClick(track) },
                    onToggleLike = { onToggleLike(track) }
                )
            }
        }
    }
}

@Composable
private fun EqScreen(
    theme: AuravynTheme,
    fontFamily: FontFamily,
    gains: List<Float>,
    bassHapticsEnabled: Boolean,
    onGainChange: (Int, Float) -> Unit,
    onReset: () -> Unit,
    onToggleHaptics: (Boolean) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        "DOLBY ATMOS DSP",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = fontFamily,
                        color = theme.accent,
                        letterSpacing = 2.sp
                    )
                    Text(
                        "Clean EQ",
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = fontFamily,
                        color = theme.text
                    )
                }
                TextButton(onClick = onReset) {
                    Text("Flat", color = theme.accent, fontWeight = FontWeight.Bold, fontFamily = fontFamily)
                }
            }
            Text(
                "Auto negative preamp + brickwall limiter active so bass boosts stay distortion-free.",
                fontSize = 12.sp,
                fontFamily = fontFamily,
                color = theme.textMuted
            )
        }

        item {
            Surface(
                color = theme.surface,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Real-time Bass Haptics",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = fontFamily,
                            color = theme.text
                        )
                        Text(
                            "Hardware sub-bass pulses (40–120Hz FFT)",
                            fontSize = 11.sp,
                            fontFamily = fontFamily,
                            color = theme.textMuted
                        )
                    }
                    Switch(
                        checked = bassHapticsEnabled,
                        onCheckedChange = onToggleHaptics,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = theme.accentText,
                            checkedTrackColor = theme.accent
                        )
                    )
                }
            }
        }

        items(EQ_LABELS.size) { idx ->
            Surface(
                color = theme.surface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(EQ_LABELS[idx], fontWeight = FontWeight.Bold, fontFamily = fontFamily, color = theme.text, fontSize = 13.sp)
                        Text(
                            "${if (gains[idx] >= 0) "+" else ""}${"%.1f".format(gains[idx])} dB",
                            fontWeight = FontWeight.Bold,
                            fontFamily = fontFamily,
                            color = theme.accent,
                            fontSize = 12.sp
                        )
                    }
                    Slider(
                        value = gains[idx],
                        onValueChange = { onGainChange(idx, it) },
                        valueRange = -6f..6f,
                        colors = SliderDefaults.colors(
                            thumbColor = theme.accent,
                            activeTrackColor = theme.accent,
                            inactiveTrackColor = theme.surfaceAlt
                        )
                    )
                }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun LibraryScreen(
    theme: AuravynTheme,
    fontFamily: FontFamily,
    likedTracks: List<YtTrack>,
    historyCount: Int,
    isSignedIn: Boolean,
    onSignInClick: () -> Unit,
    onSignOutClick: () -> Unit,
    onTrackClick: (YtTrack) -> Unit,
    onToggleLike: (YtTrack) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Text(
            "Library",
            fontSize = 28.sp,
            fontWeight = FontWeight.Black,
            fontFamily = fontFamily,
            color = theme.text
        )
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        if (isSignedIn) "YouTube Music Linked" else "Not Signed In",
                        fontWeight = FontWeight.Bold,
                        fontFamily = fontFamily,
                        color = theme.text
                    )
                    Text(
                        if (isSignedIn) "Encrypted on-device session" else "Works without account; sign in for personal feed",
                        fontSize = 11.sp,
                        fontFamily = fontFamily,
                        color = theme.textMuted
                    )
                }
                TextButton(onClick = { if (isSignedIn) onSignOutClick() else onSignInClick() }) {
                    Text(
                        if (isSignedIn) "Unlink" else "Sign In",
                        color = theme.accent,
                        fontWeight = FontWeight.Bold,
                        fontFamily = fontFamily
                    )
                }
            }
        }
        Text(
            "Liked Songs (${likedTracks.size}) · Search History ($historyCount/10) · Hi-Res Local FLAC Ready",
            fontSize = 11.sp,
            fontFamily = fontFamily,
            color = theme.textMuted
        )
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            items(likedTracks, key = { it.videoId }) { track ->
                TrackRow(
                    theme = theme,
                    fontFamily = fontFamily,
                    track = track,
                    isLiked = true,
                    onClick = { onTrackClick(track) },
                    onToggleLike = { onToggleLike(track) }
                )
            }
        }
    }
}

@Composable
private fun TrackRow(
    theme: AuravynTheme,
    fontFamily: FontFamily,
    track: YtTrack,
    isLiked: Boolean,
    onClick: () -> Unit,
    onToggleLike: () -> Unit
) {
    Surface(
        color = theme.surface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            NetworkArtwork(
                url = track.thumbnailUrl,
                fallbackColor = theme.surfaceAlt,
                accent = theme.accent,
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(12.dp))
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    track.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = fontFamily,
                    color = theme.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    listOf(track.artist, track.durationText).filter { it.isNotBlank() }.joinToString(" · "),
                    fontSize = 12.sp,
                    fontFamily = fontFamily,
                    color = theme.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onToggleLike) {
                Icon(
                    if (isLiked) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    contentDescription = "Like",
                    tint = if (isLiked) theme.accent else theme.textMuted
                )
            }
        }
    }
}

@Composable
private fun MiniPlayerBar(
    theme: AuravynTheme,
    fontFamily: FontFamily,
    track: YtTrack,
    isPlaying: Boolean,
    onExpand: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = theme.surfaceAlt,
        shape = RoundedCornerShape(22.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, theme.text.copy(alpha = 0.08f), RoundedCornerShape(22.dp))
            .clickable { onExpand() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            NetworkArtwork(
                url = track.thumbnailUrl,
                fallbackColor = theme.surface,
                accent = theme.accent,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    track.title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = fontFamily,
                    color = theme.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    track.artist,
                    fontSize = 11.sp,
                    fontFamily = fontFamily,
                    color = theme.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onTogglePlay) {
                Icon(
                    if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = "Play/Pause",
                    tint = theme.text
                )
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = theme.text)
            }
        }
    }
}

@Composable
private fun FloatingBottomBar(
    theme: AuravynTheme,
    fontFamily: FontFamily,
    activeTab: AuravynTab,
    onSelectTab: (AuravynTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(50),
            modifier = Modifier
                .weight(1f)
                .border(1.dp, theme.text.copy(alpha = 0.08f), RoundedCornerShape(50))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(AuravynTab.HOME, AuravynTab.REELS, AuravynTab.EQ, AuravynTab.LIBRARY).forEach { tab ->
                    val selected = activeTab == tab
                    Surface(
                        color = if (selected) theme.accent else Color.Transparent,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.clickable { onSelectTab(tab) }
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                tab.icon,
                                contentDescription = tab.label,
                                tint = if (selected) theme.accentText else theme.textMuted,
                                modifier = Modifier.size(19.dp)
                            )
                            Text(
                                tab.label,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = fontFamily,
                                color = if (selected) theme.accentText else theme.textMuted
                            )
                        }
                    }
                }
            }
        }

        // Detached Search orb
        Surface(
            color = if (activeTab == AuravynTab.SEARCH) theme.accent else theme.surface,
            shape = CircleShape,
            modifier = Modifier
                .size(56.dp)
                .border(1.dp, theme.text.copy(alpha = 0.08f), CircleShape)
                .clickable { onSelectTab(AuravynTab.SEARCH) }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = "Search",
                    tint = if (activeTab == AuravynTab.SEARCH) theme.accentText else theme.text,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun NowPlayingOverlay(
    theme: AuravynTheme,
    fontFamily: FontFamily,
    track: YtTrack,
    isPlaying: Boolean,
    isLiked: Boolean,
    subView: String,
    queue: List<YtTrack>,
    onChangeSubView: (String) -> Unit,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onToggleLike: () -> Unit,
    onPlayQueueItem: (YtTrack) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onOpenExternal: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(theme.surfaceAlt, theme.bg, theme.bg)
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Clean centered grab bar only (NO 4K / Card / Loop buttons)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onClose() }
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(theme.text.copy(alpha = 0.30f))
            )
        }

        // Main center area: Artwork OR In-App YT Music WebView OR Lyrics OR Queue
        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when (subView) {
                "LYRICS" -> {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(vertical = 16.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("SYNCED LYRICS", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = theme.accent, fontFamily = fontFamily, letterSpacing = 2.sp)
                        Spacer(Modifier.height(12.dp))
                        Text(track.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = theme.text, fontFamily = fontFamily)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Live YouTube Music playback ready.\nLRCLIB synced lyrics endpoint connects automatically during full playback.",
                            fontSize = 13.sp,
                            color = theme.textMuted,
                            fontFamily = fontFamily
                        )
                    }
                }
                "QUEUE" -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item {
                            Text(
                                "SMART VIBE QUEUE (${queue.size})",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = theme.accent,
                                fontFamily = fontFamily,
                                letterSpacing = 2.sp
                            )
                        }
                        items(queue, key = { it.videoId }) { qTrack ->
                            TrackRow(
                                theme = theme,
                                fontFamily = fontFamily,
                                track = qTrack,
                                isLiked = false,
                                onClick = { onPlayQueueItem(qTrack) },
                                onToggleLike = {}
                            )
                        }
                    }
                }
                else -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        // In-app embedded YouTube Music player card (keeps user inside AURAVYN)
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = theme.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                        ) {
                            if (isPlaying) {
                                AndroidView(
                                    factory = { ctx ->
                                        WebView(ctx).apply {
                                            settings.javaScriptEnabled = true
                                            settings.domStorageEnabled = true
                                            settings.mediaPlaybackRequiresUserGesture = false
                                            CookieManager.getInstance().setAcceptCookie(true)
                                            webViewClient = WebViewClient()
                                            loadUrl("https://music.youtube.com/watch?v=${track.videoId}")
                                        }
                                    },
                                    update = { wv ->
                                        val target = "https://music.youtube.com/watch?v=${track.videoId}"
                                        if (wv.url?.contains(track.videoId) != true) {
                                            wv.loadUrl(target)
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                NetworkArtwork(
                                    url = track.thumbnailUrl,
                                    fallbackColor = theme.surface,
                                    accent = theme.accent,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
            }
        }

        // Bottom Player Controls (Apple Music style: left-aligned title, Star, Dolby Atmos badge, 3-icon bar)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track.title,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = fontFamily,
                        color = theme.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        track.artist,
                        fontSize = 15.sp,
                        fontFamily = fontFamily,
                        color = theme.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onToggleLike) {
                        Icon(
                            if (isLiked) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                            contentDescription = "Like",
                            tint = if (isLiked) theme.accent else theme.text
                        )
                    }
                    IconButton(onClick = onOpenExternal) {
                        Icon(Icons.Rounded.MoreHoriz, contentDescription = "Open in YT Music", tint = theme.text)
                    }
                }
            }

            // Centered Dolby Atmos badge
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Surface(
                    color = theme.surface,
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        "Dolby Atmos · Hi-Res Lossless",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = fontFamily,
                        color = theme.accent,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
            }

            // Transport controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onPrev, modifier = Modifier.size(52.dp)) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = theme.text, modifier = Modifier.size(34.dp))
                }
                Surface(
                    color = theme.accent,
                    shape = CircleShape,
                    modifier = Modifier.size(66.dp).clickable { onTogglePlay() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = theme.accentText,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
                IconButton(onClick = onNext, modifier = Modifier.size(52.dp)) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = theme.text, modifier = Modifier.size(34.dp))
                }
            }

            // Bottom 3-icon toolbar: Lyrics (left) · AURAVYN Audio (center) · Smart Queue (right)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { onChangeSubView("LYRICS") }) {
                    Icon(Icons.Rounded.Lyrics, contentDescription = "Lyrics", tint = if (subView == "LYRICS") theme.accent else theme.textMuted, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Lyrics", fontSize = 11.sp, fontFamily = fontFamily, color = if (subView == "LYRICS") theme.accent else theme.textMuted)
                }
                TextButton(onClick = { onChangeSubView("AUDIO") }) {
                    Icon(Icons.Rounded.Headphones, contentDescription = "AURAVYN Audio", tint = if (subView == "AUDIO") theme.accent else theme.textMuted, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("AURAVYN Audio", fontSize = 11.sp, fontFamily = fontFamily, color = if (subView == "AUDIO") theme.accent else theme.textMuted)
                }
                TextButton(onClick = { onChangeSubView("QUEUE") }) {
                    Icon(Icons.Rounded.QueueMusic, contentDescription = "Smart Queue", tint = if (subView == "QUEUE") theme.accent else theme.textMuted, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Queue", fontSize = 11.sp, fontFamily = fontFamily, color = if (subView == "QUEUE") theme.accent else theme.textMuted)
                }
            }
        }
    }
}

@Composable
private fun NetworkArtwork(
    url: String,
    fallbackColor: Color,
    accent: Color,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(url) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(url) {
        if (url.isNotBlank()) {
            bitmap = withContext(Dispatchers.IO) {
                runCatching {
                    URL(url).openStream().use { BitmapFactory.decodeStream(it) }
                }.getOrNull()
            }
        }
    }

    Box(modifier = modifier.background(fallbackColor), contentAlignment = Alignment.Center) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap!!.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = accent.copy(alpha = 0.6f),
                modifier = Modifier.size(28.dp)
            )
        }
    }
}
