package com.condense

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import coil3.compose.AsyncImage
import com.condense.auth.Auth
import com.condense.data.DateGroup
import com.condense.data.Entry
import com.condense.data.Prefs
import com.condense.data.Stats
import com.condense.data.StatsCalc
import com.condense.data.SummaryMode
import com.condense.data.Tags
import com.condense.data.ThemeMode
import com.condense.notify.Notify
import com.condense.ui.CondenseTheme
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        Notify.ensureChannel(this)
        val openEntry = intent?.getStringExtra(EXTRA_OPEN_ENTRY)
        setContent {
            val ctx = LocalContext.current
            val theme by Prefs.theme(ctx).collectAsState(initial = ThemeMode.SYSTEM)
            CondenseTheme(mode = theme) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    val signedIn by Auth.uid.collectAsState()
                    if (signedIn == null) SignInScreen()
                    else AppNav(initialEntryId = openEntry)
                }
            }
        }
    }

    companion object { const val EXTRA_OPEN_ENTRY = "entry_id" }
}

@Composable
private fun SignInScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(72.dp).clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Compress, null, tint = Color.White, modifier = Modifier.size(36.dp))
        }
        Spacer(Modifier.height(24.dp))
        Text("Condense", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(6.dp))
        Text("Articles, dense.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(56.dp))
        Button(
            onClick = {
                scope.launch {
                    loading = true
                    runCatching { Auth.signInWithGoogle(ctx) }.onFailure { err = it.message }
                    loading = false
                }
            },
            enabled = !loading,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            if (loading) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary)
            else Text("Continue with Google", style = MaterialTheme.typography.titleMedium)
        }
        err?.let { Spacer(Modifier.height(16.dp)); Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun AppNav(initialEntryId: String?) {
    val nav = rememberNavController()
    LaunchedEffect(initialEntryId) {
        if (!initialEntryId.isNullOrBlank()) nav.navigate("entry/$initialEntryId")
    }
    NavHost(nav, startDestination = "home") {
        composable("home") {
            HomeScreen(
                onOpen = { id -> nav.navigate("entry/$id") },
                onFavorites = { nav.navigate("favorites") },
                onStats = { nav.navigate("stats") },
                onSettings = { nav.navigate("settings") },
            )
        }
        composable("favorites") {
            FavoritesScreen(onOpen = { id -> nav.navigate("entry/$id") }, onBack = { nav.popBackStack() })
        }
        composable("stats") {
            StatsScreen(onBack = { nav.popBackStack() })
        }
        composable("settings") {
            SettingsScreen(onBack = { nav.popBackStack() })
        }
        composable(
            "entry/{id}",
            arguments = listOf(navArgument("id") { type = NavType.StringType })
        ) { backStack ->
            val id = backStack.arguments?.getString("id").orEmpty()
            EntryScreen(id, onBack = { nav.popBackStack() })
        }
    }
}

enum class DateFilter(val label: String) {
    ALL("All"), TODAY("Today"), WEEK("This week"), MONTH("This month");
    fun matches(d: java.util.Date?): Boolean {
        if (this == ALL) return true
        if (d == null) return false
        val now = System.currentTimeMillis()
        val today = java.util.Calendar.getInstance().apply {
            timeInMillis = now; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val ts = d.time
        return when (this) {
            TODAY -> ts >= today
            WEEK -> ts >= today - 6L * 86_400_000L
            MONTH -> ts >= today - 29L * 86_400_000L
            else -> true
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(
    onOpen: (String) -> Unit,
    onFavorites: () -> Unit,
    onStats: () -> Unit,
    onSettings: () -> Unit,
) {
    val ctx = LocalContext.current
    val repo = CondenseApp.instance.repo
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<Entry>>(emptyList()) }
    val defaultMode by Prefs.defaultMode(ctx).collectAsState(initial = SummaryMode.NUKE)
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    var longPressEntry by remember { mutableStateOf<Entry?>(null) }

    // Search + filter state
    var searchMode by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var showFilters by remember { mutableStateOf(false) }
    var dateFilter by rememberSaveable { mutableStateOf(DateFilter.ALL) }
    var selectedTags by rememberSaveable { mutableStateOf(setOf<String>()) }
    var selectedDomains by rememberSaveable { mutableStateOf(setOf<String>()) }

    LaunchedEffect(Unit) { repo.entries().collectLatest { entries = it } }

    val filtered = remember(entries, query, dateFilter, selectedTags, selectedDomains) {
        entries.filter { e ->
            val matchQuery = query.isBlank() ||
                e.title.contains(query, true) ||
                e.tldr.contains(query, true) ||
                e.brief.contains(query, true) ||
                e.domain.contains(query, true) ||
                e.tags.any { it.contains(query, true) }
            val matchDate = dateFilter.matches(e.createdAt?.toDate())
            val matchTag = selectedTags.isEmpty() || e.tags.any { it in selectedTags }
            val matchDomain = selectedDomains.isEmpty() || e.domain in selectedDomains
            matchQuery && matchDate && matchTag && matchDomain
        }
    }
    val pinnedCount = remember(entries) { entries.count { it.pinned } }
    val activeFilters = (if (dateFilter != DateFilter.ALL) 1 else 0) + selectedTags.size + selectedDomains.size

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            DrawerContent(
                pinnedCount = pinnedCount,
                onFavorites = { scope.launch { drawerState.close(); onFavorites() } },
                onStats = { scope.launch { drawerState.close(); onStats() } },
                onSettings = { scope.launch { drawerState.close(); onSettings() } },
                onSignOut = { scope.launch { drawerState.close() }; Auth.signOut() },
            )
        },
    ) {
        Scaffold(
            topBar = {
                if (searchMode) {
                    SearchTopBar(
                        query = query,
                        onChange = { query = it },
                        onClose = { searchMode = false; query = "" },
                    )
                } else {
                    TopAppBar(
                        title = { Text("Condense", fontWeight = FontWeight.SemiBold) },
                        navigationIcon = {
                            IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                Icon(Icons.Default.Menu, "Menu")
                            }
                        },
                        actions = {
                            IconButton(onClick = { searchMode = true }) {
                                Icon(Icons.Default.Search, "Search")
                            }
                            BadgedBox(
                                badge = {
                                    if (activeFilters > 0) Badge { Text("$activeFilters") }
                                }
                            ) {
                                IconButton(onClick = { showFilters = true }) {
                                    Icon(Icons.Default.Tune, "Filters")
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                            scrolledContainerColor = MaterialTheme.colorScheme.background,
                        ),
                    )
                }
            }
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                // Active filter chips row
                if (activeFilters > 0) {
                    ActiveFiltersRow(
                        dateFilter = dateFilter,
                        tags = selectedTags,
                        domains = selectedDomains,
                        onClearDate = { dateFilter = DateFilter.ALL },
                        onRemoveTag = { selectedTags = selectedTags - it },
                        onRemoveDomain = { selectedDomains = selectedDomains - it },
                        onClearAll = { dateFilter = DateFilter.ALL; selectedTags = emptySet(); selectedDomains = emptySet() },
                    )
                }

                if (entries.isEmpty()) {
                    EmptyState()
                } else {
                    val s = remember(entries) { StatsCalc.fromEntries(entries) }
                    val grouped = filtered.groupBy { DateGroup.bucket(it.createdAt?.toDate()) }
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = 40.dp)) {
                        item("stats") { CompactStatsLine(today = s.today, thisWeek = s.thisWeek, total = s.total) }
                        grouped.forEach { (label, items) ->
                            item("h_$label") { SectionHeader(label) }
                            items(items, key = { it.id }) { e ->
                                SwipeRow(onDelete = { scope.launch { runCatching { repo.delete(e.id) } } }) {
                                    EntryCard(
                                        entry = e,
                                        defaultMode = defaultMode,
                                        onClick = { onOpen(e.id) },
                                        onLongPress = { longPressEntry = e },
                                        onTogglePin = { scope.launch { runCatching { repo.togglePin(e.id, !e.pinned) } } },
                                    )
                                }
                            }
                        }
                        if (filtered.isEmpty() && entries.isNotEmpty()) {
                            item { Text("No matches.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
        }
    }

    longPressEntry?.let { e ->
        LongPressSheet(
            entry = e,
            defaultMode = defaultMode,
            onDismiss = { longPressEntry = null },
            onDelete = { scope.launch { runCatching { repo.delete(e.id) } }; longPressEntry = null },
        )
    }

    if (showFilters) {
        FilterSheet(
            allEntries = entries,
            dateFilter = dateFilter,
            selectedTags = selectedTags,
            selectedDomains = selectedDomains,
            onDateChange = { dateFilter = it },
            onTagsChange = { selectedTags = it },
            onDomainsChange = { selectedDomains = it },
            onClearAll = { dateFilter = DateFilter.ALL; selectedTags = emptySet(); selectedDomains = emptySet() },
            onDismiss = { showFilters = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchTopBar(query: String, onChange: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TopAppBar(
        title = {
            TextField(
                value = query,
                onValueChange = onChange,
                placeholder = { Text("Search summaries…") },
                singleLine = true,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        },
        actions = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Close, "Clear") }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            scrolledContainerColor = MaterialTheme.colorScheme.background,
        ),
    )
}

@Composable
private fun CompactStatsLine(today: Int, thisWeek: Int, total: Int) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatInlineLabel("$today", "today")
        StatInlineLabel("$thisWeek", "this week")
        StatInlineLabel("$total", "total")
    }
}

@Composable
private fun StatInlineLabel(value: String, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(value, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ActiveFiltersRow(
    dateFilter: DateFilter,
    tags: Set<String>,
    domains: Set<String>,
    onClearDate: () -> Unit,
    onRemoveTag: (String) -> Unit,
    onRemoveDomain: (String) -> Unit,
    onClearAll: () -> Unit,
) {
    androidx.compose.foundation.lazy.LazyRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dateFilter != DateFilter.ALL) item("date") { FilterChipRemove(dateFilter.label, onClick = onClearDate) }
        items(tags.toList()) { t -> FilterChipRemove(Tags.label(t), color = Tags.color(t), onClick = { onRemoveTag(t) }) }
        items(domains.toList()) { d -> FilterChipRemove(d, onClick = { onRemoveDomain(d) }) }
        item("clear") {
            TextButton(onClick = onClearAll, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                Text("Clear all", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun FilterChipRemove(text: String, color: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.14f),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = MaterialTheme.typography.labelMedium, color = color)
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Default.Close, null, modifier = Modifier.size(12.dp), tint = color)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheet(
    allEntries: List<Entry>,
    dateFilter: DateFilter,
    selectedTags: Set<String>,
    selectedDomains: Set<String>,
    onDateChange: (DateFilter) -> Unit,
    onTagsChange: (Set<String>) -> Unit,
    onDomainsChange: (Set<String>) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val availableTags = remember(allEntries) {
        allEntries.flatMap { it.tags }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
    }
    val availableDomains = remember(allEntries) {
        allEntries.map { it.domain }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Filters", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClearAll) { Text("Clear all") }
            }
            Spacer(Modifier.height(12.dp))

            Text("DATE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
            Spacer(Modifier.height(6.dp))
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(DateFilter.values().toList()) { df ->
                    val isSel = df == dateFilter
                    FilterPickChip(df.label, isSel) { onDateChange(df) }
                }
            }

            Spacer(Modifier.height(14.dp))
            ExpandableFilter(title = "TOPIC", activeCount = selectedTags.size, initiallyOpen = selectedTags.isNotEmpty()) {
                if (availableTags.isEmpty()) {
                    Text("No tagged entries yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    FlowChipRow(items = availableTags) { tag ->
                        val isSel = tag in selectedTags
                        val color = Tags.color(tag)
                        FilterPickChip(Tags.label(tag), isSel, color) {
                            onTagsChange(if (isSel) selectedTags - tag else selectedTags + tag)
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            ExpandableFilter(title = "SOURCE", activeCount = selectedDomains.size, initiallyOpen = selectedDomains.isNotEmpty()) {
                if (availableDomains.isEmpty()) {
                    Text("No entries yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    FlowChipRow(items = availableDomains.take(20)) { domain ->
                        val isSel = domain in selectedDomains
                        FilterPickChip(domain, isSel) {
                            onDomainsChange(if (isSel) selectedDomains - domain else selectedDomains + domain)
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ExpandableFilter(
    title: String,
    activeCount: Int,
    initiallyOpen: Boolean = false,
    content: @Composable () -> Unit,
) {
    var open by remember { mutableStateOf(initiallyOpen) }
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { open = !open }
                .padding(vertical = 10.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold)
            if (activeCount > 0) {
                Spacer(Modifier.width(8.dp))
                Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primary) {
                    Text(
                        "$activeCount",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Icon(
                if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        androidx.compose.animation.AnimatedVisibility(visible = open) {
            Column(Modifier.padding(start = 4.dp, top = 4.dp, bottom = 8.dp)) { content() }
        }
    }
}

@Composable
private fun FilterPickChip(text: String, selected: Boolean, color: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) color.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) color else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selected) {
                Icon(Icons.Default.Check, null, modifier = Modifier.size(13.dp), tint = color)
                Spacer(Modifier.width(4.dp))
            }
            Text(text, style = MaterialTheme.typography.labelMedium, color = if (selected) color else MaterialTheme.colorScheme.onSurface)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> FlowChipRow(items: List<T>, content: @Composable (T) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { items.forEach { content(it) } }
}

@Composable
private fun DrawerContent(
    pinnedCount: Int,
    onFavorites: () -> Unit,
    onStats: () -> Unit,
    onSettings: () -> Unit,
    onSignOut: () -> Unit,
) {
    ModalDrawerSheet(drawerContainerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Default.Compress, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Condense", style = MaterialTheme.typography.titleLarge)
                    Text("Articles, dense.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(24.dp))
            NavigationDrawerItem(
                label = { Row(verticalAlignment = Alignment.CenterVertically) { Text("Favorites"); if (pinnedCount > 0) { Spacer(Modifier.width(8.dp)); Badge { Text("$pinnedCount") } } } },
                icon = { Icon(Icons.Default.Star, null) },
                selected = false,
                onClick = onFavorites,
            )
            NavigationDrawerItem(
                label = { Text("Stats") },
                icon = { Icon(Icons.Default.QueryStats, null) },
                selected = false,
                onClick = onStats,
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            NavigationDrawerItem(
                label = { Text("Settings") },
                icon = { Icon(Icons.Default.Settings, null) },
                selected = false,
                onClick = onSettings,
            )
            NavigationDrawerItem(
                label = { Text("Sign out") },
                icon = { Icon(Icons.AutoMirrored.Filled.Logout, null) },
                selected = false,
                onClick = onSignOut,
            )
            Spacer(Modifier.weight(1f))
            Text("v0.2.0", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
        }
    }
}

@Composable
private fun SectionHeader(label: String) {
    Text(
        label.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        letterSpacing = 1.sp,
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun EntryCard(
    entry: Entry,
    defaultMode: SummaryMode,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onTogglePin: () -> Unit,
) {
    var mode by remember(entry.id, defaultMode) { mutableStateOf(defaultMode) }
    val text = mode.text(entry)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
            .pointerInput(entry.id) {
                detectTapGesturesCompat(onClick = onClick, onLongPress = { onLongPress() })
            }
    ) {
        Column(Modifier.padding(14.dp)) {
            // top row: favicon, domain, time, tags
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AsyncImage(model = entry.favicon, contentDescription = null, modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)))
                Text(entry.domain, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (entry.tags.isNotEmpty()) {
                    entry.tags.take(2).forEach { TagChip(it) }
                }
                Spacer(Modifier.weight(1f))
                Text(formatRelative(entry.createdAt?.toDate()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            // title + star
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    entry.title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = onTogglePin, modifier = Modifier.size(32.dp).offset(y = (-4).dp)) {
                    Icon(
                        if (entry.pinned) Icons.Default.Star else Icons.Default.StarBorder,
                        contentDescription = if (entry.pinned) "Unpin" else "Pin",
                        tint = if (entry.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f))
            Spacer(Modifier.height(10.dp))
            ModeChip(mode = mode, onClick = { mode = mode.next() })
        }
    }
}

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectTapGesturesCompat(
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    detectTapGestures(
        onTap = { onClick() },
        onLongPress = { onLongPress() },
    )
}

@Composable
private fun TagChip(tag: String) {
    val color = Tags.color(tag)
    Surface(shape = RoundedCornerShape(6.dp), color = color.copy(alpha = 0.16f)) {
        Text(
            Tags.label(tag),
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ModeChip(mode: SummaryMode, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(mode.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Default.UnfoldMore, null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SwipeRow(onDelete: () -> Unit, content: @Composable () -> Unit) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val revealPx = with(density) { 120.dp.toPx() }
    var dragX by remember { mutableStateOf(0f) }
    val animX by animateFloatAsState(targetValue = dragX, animationSpec = spring(stiffness = 700f), label = "swipeX")
    Box(Modifier.fillMaxWidth()) {
        if (dragX < -8f) {
            Box(
                Modifier.matchParentSize().padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.errorContainer),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(end = 20.dp).clickable { onDelete(); dragX = 0f },
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.onError, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Delete", color = MaterialTheme.colorScheme.onError, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        Box(
            Modifier
                .offset { IntOffset(animX.toInt(), 0) }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { _, drag -> dragX = (dragX + drag).coerceIn(-revealPx, 0f) },
                        onDragEnd = { dragX = if (dragX < -revealPx / 2) -revealPx else 0f }
                    )
                }
        ) { content() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LongPressSheet(
    entry: Entry,
    defaultMode: SummaryMode,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    val ctx = LocalContext.current
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val text = defaultMode.text(entry)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).fillMaxWidth()) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(14.dp))
            SheetAction(Icons.Default.Share, "Share summary") { shareSummary(ctx, entry, defaultMode); scope.launch { sheet.hide() }; onDismiss() }
            SheetAction(Icons.Default.ContentCopy, "Copy nuke") { copyToClipboard(ctx, entry.title, entry.nuke.ifBlank { entry.tldr }); scope.launch { sheet.hide() }; onDismiss() }
            SheetAction(Icons.Default.DeleteOutline, "Delete", tint = MaterialTheme.colorScheme.error) { onDelete() }
        }
    }
}

@Composable
private fun SheetAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color = LocalContentColor.current, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 14.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint)
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.titleSmall, color = tint)
    }
}

@Composable
private fun EmptyState() {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(28.dp)) }
        Spacer(Modifier.height(18.dp))
        Text("Nothing condensed yet", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "Share any article from Chrome → choose Condense.\nThe summary lives here forever.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

// ──────────────────────────── Entry detail ────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntryScreen(id: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val repo = CondenseApp.instance.repo
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var entry by remember(id) { mutableStateOf<Entry?>(null) }
    val defaultMode by Prefs.defaultMode(ctx).collectAsState(initial = SummaryMode.NUKE)
    var mode by remember(id, defaultMode) { mutableStateOf(defaultMode) }
    var regenerating by remember { mutableStateOf(false) }
    var regenError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(id) { entry = repo.entry(id) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    entry?.let { e ->
                        IconButton(
                            onClick = {
                                regenError = null
                                regenerating = true
                                scope.launch {
                                    runCatching { repo.condenseAndStore(e.url, forceRefresh = true) }
                                        .onSuccess { entry = repo.entry(id) }
                                        .onFailure { regenError = it.message }
                                    regenerating = false
                                }
                            },
                            enabled = !regenerating,
                        ) {
                            if (regenerating) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            else Icon(Icons.Default.Refresh, "Re-condense")
                        }
                        IconButton(onClick = { scope.launch { runCatching { repo.delete(e.id) }; onBack() } }) {
                            Icon(Icons.Default.DeleteOutline, "Delete")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.background),
            )
        }
    ) { pad ->
        val e = entry
        if (e == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            Column(
                Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AsyncImage(model = e.favicon, contentDescription = null, modifier = Modifier.size(16.dp).clip(RoundedCornerShape(3.dp)))
                    Text(e.domain, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("·", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatDate(e.createdAt?.toDate()), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (e.tags.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { e.tags.forEach { TagChip(it) } }
                }
                Text(
                    e.title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary,
                    textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                    modifier = Modifier.clickable { uri.openUri(e.url) }
                )
                SegmentedTabs(SummaryMode.values().toList(), mode, onSelect = { mode = it })
                SummaryBlock(mode.text(e), mode)
                regenError?.let { Text("Re-condense failed: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

@Composable
private fun SegmentedTabs(options: List<SummaryMode>, selected: SummaryMode, onSelect: (SummaryMode) -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(4.dp)) {
            options.forEach { o ->
                val isSel = o == selected
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(9.dp))
                        .background(if (isSel) MaterialTheme.colorScheme.surface else Color.Transparent)
                        .clickable { onSelect(o) }.padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(o.label, style = MaterialTheme.typography.labelLarge,
                        color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun SummaryBlock(text: String, mode: SummaryMode) {
    val fontSize = when (mode) { SummaryMode.NUKE -> 22.sp; SummaryMode.TLDR -> 18.sp; SummaryMode.BRIEF -> 16.sp }
    val lineHeight = when (mode) { SummaryMode.NUKE -> 30.sp; SummaryMode.TLDR -> 27.sp; SummaryMode.BRIEF -> 24.sp }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp)),
    ) {
        Text(text, modifier = Modifier.padding(20.dp), fontSize = fontSize, lineHeight = lineHeight, fontWeight = FontWeight.Normal)
    }
}

// ──────────────────────────── Favorites screen ────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FavoritesScreen(onOpen: (String) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val repo = CondenseApp.instance.repo
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<Entry>>(emptyList()) }
    val defaultMode by Prefs.defaultMode(ctx).collectAsState(initial = SummaryMode.NUKE)
    LaunchedEffect(Unit) { repo.entries().collectLatest { entries = it.filter { e -> e.pinned } } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Favorites") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.background),
            )
        }
    ) { pad ->
        if (entries.isEmpty()) {
            Column(
                Modifier.padding(pad).fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Default.StarBorder, null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Text("No favorites yet", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text("Tap ☆ on any entry to pin it here.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(entries, key = { it.id }) { e ->
                    EntryCard(
                        entry = e,
                        defaultMode = defaultMode,
                        onClick = { onOpen(e.id) },
                        onLongPress = { },
                        onTogglePin = { scope.launch { runCatching { repo.togglePin(e.id, !e.pinned) } } },
                    )
                }
            }
        }
    }
}

// ──────────────────────────── Stats screen ────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatsScreen(onBack: () -> Unit) {
    val repo = CondenseApp.instance.repo
    var entries by remember { mutableStateOf<List<Entry>>(emptyList()) }
    LaunchedEffect(Unit) { repo.entries().collectLatest { entries = it } }
    val stats = remember(entries) { StatsCalc.fromEntries(entries) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Stats") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.background),
            )
        }
    ) { pad ->
        if (entries.isEmpty()) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Condense some articles to see stats.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Spacer(Modifier.height(4.dp))
                StatsOverviewCard(stats)
                StatsCompressionCard(stats)
                StatsTagsCard(stats)
                StatsSourcesCard(stats)
                StatsDailyCard(stats)
                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

@Composable
private fun StatsOverviewCard(s: Stats) {
    StatsBox(title = "Overview") {
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            StatLabelValue(label = "Total", value = "${s.total}")
            StatLabelValue(label = "Today", value = "${s.today}")
            StatLabelValue(label = "This week", value = "${s.thisWeek}")
        }
        Spacer(Modifier.height(12.dp))
        Text("Reading time saved: ${StatsCalc.formatMinutes(s.readingMinutesSaved)} (at 250 wpm)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StatsCompressionCard(s: Stats) {
    val ratio = if (s.compressionRatio > 0) "%.0f×".format(s.compressionRatio) else "—"
    val avg = if (s.avgCondenseMs > 0) "%.1fs".format(s.avgCondenseMs / 1000.0) else "—"
    val origMax = s.totalOriginalChars.coerceAtLeast(1L).toFloat()
    val nukeFrac = (s.totalNukeChars / origMax).coerceAtMost(1f)
    val tldrFrac = (s.totalTldrChars / origMax).coerceAtMost(1f)
    val briefFrac = (s.totalBriefChars / origMax).coerceAtMost(1f)
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant

    StatsBox(title = "Compression") {
        // Big headline ratio
        Row(verticalAlignment = Alignment.Bottom) {
            Text(ratio, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text("smaller", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "${StatsCalc.formatBytes(s.totalOriginalChars)} chars → ${StatsCalc.formatBytes(s.totalTldrChars)} chars (TL;DR)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(14.dp))

        // Visual bars — relative widths
        CompressionBar("Original", 1f, StatsCalc.formatBytes(s.totalOriginalChars), track, primary, fullAlpha = 0.85f)
        Spacer(Modifier.height(6.dp))
        CompressionBar("Brief", briefFrac.coerceAtLeast(0.005f), StatsCalc.formatBytes(s.totalBriefChars), track, primary, fullAlpha = 0.55f)
        Spacer(Modifier.height(6.dp))
        CompressionBar("TL;DR", tldrFrac.coerceAtLeast(0.005f), StatsCalc.formatBytes(s.totalTldrChars), track, primary, fullAlpha = 0.35f)
        Spacer(Modifier.height(6.dp))
        CompressionBar("Nuke", nukeFrac.coerceAtLeast(0.005f), StatsCalc.formatBytes(s.totalNukeChars), track, primary, fullAlpha = 0.18f)

        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            StatLabelValue(label = "Reading saved", value = StatsCalc.formatMinutes(s.readingMinutesSaved))
            StatLabelValue(label = "Avg condense", value = avg)
        }
    }
}

@Composable
private fun CompressionBar(label: String, fraction: Float, valueText: String, trackColor: Color, fillColor: Color, fullAlpha: Float) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(56.dp))
            Box(
                Modifier
                    .weight(1f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(trackColor)
            ) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(fraction)
                        .clip(RoundedCornerShape(7.dp))
                        .background(fillColor.copy(alpha = fullAlpha))
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(valueText, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(56.dp), color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun StatsTagsCard(s: Stats) {
    StatsBox(title = "By topic") {
        if (s.byTag.isEmpty()) { Text("No tag data yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); return@StatsBox }
        val sorted = s.byTag.entries.sortedByDescending { it.value }
        val total = sorted.sumOf { it.value }
        val slices = sorted.map { PieSlice(label = it.key, value = it.value.toFloat(), color = Tags.color(it.key)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            PieChart(slices = slices, modifier = Modifier.size(120.dp))
            Spacer(Modifier.width(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                sorted.take(6).forEach { (tag, n) ->
                    val pct = if (total > 0) (n * 100 / total) else 0
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(Tags.color(tag)))
                        Spacer(Modifier.width(6.dp))
                        Text(Tags.label(tag), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Text("$n · $pct%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatsSourcesCard(s: Stats) {
    StatsBox(title = "By source") {
        if (s.bySource.isEmpty()) { Text("No source data yet.", style = MaterialTheme.typography.bodyMedium); return@StatsBox }
        val sorted = s.bySource.entries.sortedByDescending { it.value }
        val top = sorted.take(5)
        val otherCount = sorted.drop(5).sumOf { it.value }
        val palette = listOf(
            Color(0xFF0B5FFF), Color(0xFF10B981), Color(0xFFF59E0B),
            Color(0xFFEC4899), Color(0xFF8B5CF6), Color(0xFF6B7280),
        )
        val slices = top.mapIndexed { i, e -> PieSlice(e.key, e.value.toFloat(), palette[i]) } +
            (if (otherCount > 0) listOf(PieSlice("other", otherCount.toFloat(), palette[5])) else emptyList())
        val total = (top.sumOf { it.value } + otherCount).coerceAtLeast(1)
        Row(verticalAlignment = Alignment.CenterVertically) {
            PieChart(slices = slices, modifier = Modifier.size(120.dp))
            Spacer(Modifier.width(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                slices.forEachIndexed { i, slice ->
                    val pct = (slice.value * 100 / total).toInt()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(slice.color))
                        Spacer(Modifier.width(6.dp))
                        Text(slice.label, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text("${slice.value.toInt()} · $pct%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatsDailyCard(s: Stats) {
    StatsBox(title = "Last 7 days") {
        val maxV = s.daily7.maxOf { it.count }.coerceAtLeast(1)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth().height(96.dp)) {
            s.daily7.forEach { d ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                    Text(if (d.count > 0) "${d.count}" else "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    val h = (d.count.toFloat() / maxV * 60).dp.coerceAtLeast(2.dp)
                    Box(Modifier.width(16.dp).height(h).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primary))
                    Spacer(Modifier.height(4.dp))
                    Text(d.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun StatsBox(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun StatLabelValue(label: String, value: String) {
    Column {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private data class PieSlice(val label: String, val value: Float, val color: Color)

@Composable
private fun PieChart(slices: List<PieSlice>, modifier: Modifier = Modifier) {
    val total = slices.sumOf { it.value.toDouble() }.toFloat().coerceAtLeast(0.0001f)
    Canvas(modifier) {
        val r = min(size.width, size.height) / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        var start = -90f
        slices.forEach { s ->
            val sweep = s.value / total * 360f
            drawArc(
                color = s.color,
                startAngle = start,
                sweepAngle = sweep,
                useCenter = true,
                topLeft = Offset(center.x - r, center.y - r),
                size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
            )
            start += sweep
        }
        // donut hole
        drawCircle(color = Color.White.copy(alpha = 0f), radius = r * 0.55f, center = center, style = Stroke(width = 0f))
        drawCircle(color = androidx.compose.ui.graphics.Color(0xFFFAFAFB), radius = r * 0.55f, center = center)
    }
}

// ──────────────────────────── Settings screen ────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme by Prefs.theme(ctx).collectAsState(initial = ThemeMode.SYSTEM)
    val defaultMode by Prefs.defaultMode(ctx).collectAsState(initial = SummaryMode.NUKE)
    var confirmClear by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.background),
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            SectionHeader("Appearance")
            SettingCard {
                SegmentedRow(
                    options = listOf("System", "Light", "Dark"),
                    selectedIndex = theme.ordinal,
                    onSelect = { i -> scope.launch { Prefs.setTheme(ctx, ThemeMode.values()[i]) } }
                )
            }
            Spacer(Modifier.height(8.dp))
            SectionHeader("Default summary length")
            SettingCard {
                SegmentedRow(
                    options = SummaryMode.values().map { it.label },
                    selectedIndex = defaultMode.ordinal,
                    onSelect = { i -> scope.launch { Prefs.setDefaultMode(ctx, SummaryMode.values()[i]) } }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    when (SummaryMode.values()[defaultMode.ordinal]) {
                        SummaryMode.NUKE -> "One sentence. The absolute essence."
                        SummaryMode.TLDR -> "1-2 sentences. Core claim + takeaway."
                        SummaryMode.BRIEF -> "~120 words. Full key points."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            SectionHeader("Data")
            SettingCard {
                TextButton(onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.DeleteSweep, null, tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp))
                    Text("Clear all history", color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.height(8.dp))
            SectionHeader("Account")
            SettingCard {
                TextButton(onClick = { Auth.signOut() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.AutoMirrored.Filled.Logout, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Sign out")
                }
            }
            Spacer(Modifier.height(24.dp))
            Text("Condense v0.2.0 · Groq llama-3.3-70b", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 32.dp))
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear all history?") },
            text = { Text("This deletes every condensed entry from your account. Cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch { runCatching { CondenseApp.instance.repo.deleteAll() } }
                }) { Text("Delete all", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SettingCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)),
    ) { Column(Modifier.padding(14.dp), content = content) }
}

@Composable
private fun SegmentedRow(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(4.dp)) {
            options.forEachIndexed { i, o ->
                val isSel = i == selectedIndex
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                        .background(if (isSel) MaterialTheme.colorScheme.surface else Color.Transparent)
                        .clickable { onSelect(i) }.padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(o, style = MaterialTheme.typography.labelMedium,
                        color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }
    }
}

// ──────────────────────────── helpers ────────────────────────────

private fun copyToClipboard(ctx: Context, title: String, body: String) {
    val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cb.setPrimaryClip(ClipData.newPlainText(title, body))
}

private fun shareSummary(ctx: Context, e: Entry, mode: SummaryMode) {
    val body = buildString {
        appendLine(e.title); appendLine()
        appendLine(mode.text(e)); appendLine()
        append(e.url)
    }
    val i = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, e.title)
        putExtra(Intent.EXTRA_TEXT, body)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    ctx.startActivity(Intent.createChooser(i, "Share summary"))
}

private fun formatDate(d: Date?): String {
    if (d == null) return ""
    return SimpleDateFormat("d MMM yyyy · HH:mm", Locale.getDefault()).format(d)
}

private fun formatRelative(d: Date?): String {
    if (d == null) return ""
    val diff = System.currentTimeMillis() - d.time
    return when {
        diff < 60_000 -> "now"
        diff < 3_600_000 -> "${diff / 60_000}m"
        diff < 86_400_000 -> "${diff / 3_600_000}h"
        diff < 7L * 86_400_000 -> "${diff / 86_400_000}d"
        else -> SimpleDateFormat("d MMM", Locale.getDefault()).format(d)
    }
}
