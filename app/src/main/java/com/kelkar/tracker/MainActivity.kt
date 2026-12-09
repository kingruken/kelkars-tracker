package com.kelkar.tracker

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

private val Ink = Color(0xFF0F172A)
private val Slate = Color(0xFF475569)
private val Line = Color(0xFFE2E8F0)
private val Ground = Color(0xFFF8FAFC)
private val LinkBlue = Color(0xFF1D4ED8)

class MainActivity : ComponentActivity() {
    private val openKey = mutableStateOf<String?>(null)
    private val openConfirm = mutableStateOf(false)

    companion object {
        const val EXTRA_CONFIRM = "confirm_paid"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        openKey.value = intent?.getStringExtra(PremiumWidget.EXTRA_KEY)
        openConfirm.value = intent?.getBooleanExtra(EXTRA_CONFIRM, false) ?: false
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Ink,
                    onPrimary = Color.White,
                    background = Ground,
                    surface = Ground,
                    onBackground = Ink,
                    onSurface = Ink,
                ),
            ) {
                App(openKey, openConfirm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openConfirm.value = intent.getBooleanExtra(EXTRA_CONFIRM, false)
        openKey.value = intent.getStringExtra(PremiumWidget.EXTRA_KEY)
    }
}

private sealed interface Screen {
    data object List : Screen
    data class Detail(val key: String, val confirm: Boolean = false) : Screen
    data object Settings : Screen
}

private sealed interface Data {
    data object Loading : Data
    data object NoCalendar : Data
    data class Ready(val premiums: kotlin.collections.List<Premium>, val today: LocalDate, val trackFrom: LocalDate) : Data
}

private fun loadData(ctx: Context): Data {
    if (CalendarRepo.calendarId(ctx) == null) return Data.NoCalendar
    val today = LocalDate.now()
    val trackFrom = CalendarRepo.trackingStart(ctx)
    val all = CalendarRepo.load(ctx, today.minusDays(60), today.plusDays(400))
    return Data.Ready(all, today, trackFrom)
}

@Composable
private fun App(openKey: MutableState<String?>, openConfirm: MutableState<Boolean>) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasPermission by remember { mutableStateOf(CalendarRepo.hasPermission(ctx)) }
    var refresh by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<Data>(Data.Loading) }
    var screen by remember { mutableStateOf<Screen>(Screen.List) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        hasPermission = CalendarRepo.hasPermission(ctx)
        refresh++
    }

    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        scope.launch(Dispatchers.IO) { Notifier.check(ctx) }
    }

    LifecycleResumeEffect(Unit) {
        hasPermission = CalendarRepo.hasPermission(ctx)
        refresh++
        onPauseOrDispose { }
    }

    // Ask for notifications once, right after calendar access is in place.
    LaunchedEffect(hasPermission) {
        if (!hasPermission) return@LaunchedEffect
        val prefs = ctx.getSharedPreferences("tracker", Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 && !Notifier.canPost(ctx) && !prefs.getBoolean("asked_notifications", false)) {
            prefs.edit().putBoolean("asked_notifications", true).apply()
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(hasPermission, refresh) {
        if (!hasPermission) return@LaunchedEffect
        data = withContext(Dispatchers.IO) { loadData(ctx) }
        PremiumWidget.updateAll(ctx)
        withContext(Dispatchers.IO) { Notifier.check(ctx) }
    }

    LaunchedEffect(openKey.value) {
        val key = openKey.value
        if (key != null) {
            screen = Screen.Detail(key, openConfirm.value)
            openKey.value = null
            openConfirm.value = false
        }
    }

    BackHandler(enabled = screen != Screen.List) { screen = Screen.List }

    if (!hasPermission) {
        PermissionScreen(
            onAllow = {
                permissionLauncher.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
            },
        )
        return
    }

    val current = data
    when {
        current is Data.Loading -> LoadingScreen()
        current is Data.NoCalendar || screen == Screen.Settings -> CalendarScreen(
            missing = current is Data.NoCalendar,
            onBack = if (current is Data.NoCalendar) null else ({ screen = Screen.List }),
            onPick = { id ->
                CalendarRepo.setCalendarId(ctx, id)
                screen = Screen.List
                refresh++
            },
        )
        current is Data.Ready -> {
            val s = screen
            val selected = (s as? Screen.Detail)?.let { d -> current.premiums.firstOrNull { it.key == d.key } }
            if (selected != null) {
                DetailScreen(
                    p = selected,
                    today = current.today,
                    askFirst = (s as Screen.Detail).confirm,
                    onBack = { screen = Screen.List },
                    onSetPaid = { paid ->
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { CalendarRepo.setPaid(ctx, selected, paid) }
                            if (!ok) Toast.makeText(ctx, "Couldn't update the calendar", Toast.LENGTH_LONG).show()
                            if (ok && paid) Notifier.cancel(ctx, selected)
                            // A marked occurrence becomes its own event, so follow it by date.
                            val reloaded = withContext(Dispatchers.IO) { loadData(ctx) }
                            data = reloaded
                            if (reloaded is Data.Ready) {
                                val same = reloaded.premiums.firstOrNull {
                                    it.date == selected.date && it.plan == selected.plan && it.person == selected.person
                                }
                                screen = if (same != null) Screen.Detail(same.key) else Screen.List
                            }
                            PremiumWidget.updateAll(ctx)
                        }
                    },
                )
            } else {
                ListScreen(
                    all = current.premiums,
                    today = current.today,
                    trackFrom = current.trackFrom,
                    onOpen = { screen = Screen.Detail(it) },
                    onSettings = { screen = Screen.Settings },
                )
            }
        }
    }
}

// ---------- Shared pieces ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Bar(title: String, onBack: (() -> Unit)?, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title, fontWeight = FontWeight.ExtraBold, fontSize = if (onBack == null) 22.sp else 18.sp) },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        },
        actions = { actions() },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Ground),
    )
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(1.dp, Line),
    ) { content() }
}

@Composable
private fun StatusChip(p: Premium, today: LocalDate) {
    val days = Style.daysUntil(p.date, today)
    val color = if (p.paid) Color(Style.PAID) else Color(Style.urgency(days))
    Text(
        text = if (p.paid) "Paid" else Style.chipLabel(days),
        color = color,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .background(color.copy(alpha = 0.1f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

private fun amountValue(p: Premium): Long = p.amount?.filter { it.isDigit() }?.toLongOrNull() ?: 0L

// ---------- Screens ----------

@Composable
private fun LoadingScreen() {
    Box(Modifier.fillMaxSize().background(Ground), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = Ink)
    }
}

@Composable
private fun PermissionScreen(onAllow: () -> Unit) {
    val ctx = LocalContext.current
    Column(
        modifier = Modifier.fillMaxSize().background(Ground).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Kelkar's Tracker", fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
        Spacer(Modifier.height(12.dp))
        Text(
            "The app reads premiums from your \"Insurance Details\" calendar, and writes \"Paid\" back to it when you mark one paid. Nothing leaves your Google account.",
            fontSize = 16.sp, color = Slate, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        Button(onClick = onAllow, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text("Allow calendar access", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        TextButton(onClick = {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
            )
        }) { Text("Open app settings", color = LinkBlue) }
    }
}

@Composable
private fun CalendarScreen(missing: Boolean, onBack: (() -> Unit)?, onPick: (Long) -> Unit) {
    val ctx = LocalContext.current
    val calendars = remember { CalendarRepo.calendars(ctx) }
    val currentName = remember { CalendarRepo.calendarName(ctx) }
    val trackFrom = remember { CalendarRepo.trackingStart(ctx) }
    val version = remember {
        try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        } catch (e: Exception) {
            null
        }
    }
    Scaffold(topBar = { Bar(if (missing) "Choose calendar" else "Settings", onBack) }, containerColor = Ground) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    if (missing) {
                        "Couldn't find a calendar called \"${CalendarRepo.DEFAULT_CALENDAR_NAME}\" on this phone. Check that it is syncing in your calendar app, or pick the right one below."
                    } else {
                        "Premiums are read from this calendar."
                    },
                    color = Slate, fontSize = 15.sp,
                )
            }
            item {
                Card {
                    Column {
                        calendars.forEachIndexed { i, c ->
                            if (i > 0) HorizontalDivider(color = Line)
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { onPick(c.id) }.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(c.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Text(c.account, fontSize = 13.sp, color = Slate)
                                }
                                if (c.name == currentName) Icon(Icons.Filled.Check, contentDescription = "Selected", tint = Ink)
                            }
                        }
                        if (calendars.isEmpty()) {
                            Text("No calendars on this phone yet.", modifier = Modifier.padding(16.dp), color = Slate)
                        }
                    }
                }
            }
            if (!missing) {
                item { ReminderSettings() }
                item {
                    Text(
                        "Overdue warnings count from ${Style.plain(trackFrom)}, the day the app was first opened.",
                        color = Slate, fontSize = 13.sp,
                    )
                }
                item {
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Kelkar's Tracker", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ink)
                        Text("Made by Ruken · version ${version ?: "?"}", fontSize = 13.sp, color = Slate)
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroCard(next: NextUp, today: LocalDate, onClick: () -> Unit) {
    val p = next.premium
    val days = Style.daysUntil(p.date, today)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(Style.urgency(days)), RoundedCornerShape(24.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        val top = when {
            days < 0 -> "Overdue"
            days == 0L -> "Due today"
            else -> "Next premium"
        }
        Text("${top.uppercase()} · ${Style.short(p.date).uppercase()}", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
        Text(Style.bigLabel(days), color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 42.sp)
        Text(p.plan, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val more = if (next.sameDay > 0) " · +${next.sameDay} more that day" else ""
        Text(listOfNotNull(p.person, p.amount).joinToString(" · ") + more, color = Color.White.copy(alpha = 0.9f), fontSize = 14.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListScreen(
    all: kotlin.collections.List<Premium>,
    today: LocalDate,
    trackFrom: LocalDate,
    onOpen: (String) -> Unit,
    onSettings: () -> Unit,
) {
    var who by remember { mutableStateOf("All") }
    val next = Selection.next(all, today, trackFrom)
    val people = listOf("All") + all.map { Parser.firstName(it.person) }.filter { it.isNotBlank() }.distinct()
    val shown = all.filter { who == "All" || Parser.firstName(it.person) == who }
    val overdue = shown.filter { !it.paid && it.date.isBefore(today) && !it.date.isBefore(trackFrom) }
    val upcoming = shown.filter { !it.date.isBefore(today) }
    val recentlyPaid = shown.filter { it.paid && it.date.isBefore(today) }.sortedByDescending { it.date }
    val months = upcoming.groupBy { YearMonth.from(it.date) }.toSortedMap()

    Scaffold(
        topBar = {
            Bar("Kelkar's Tracker", null) {
                IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = "Settings") }
            }
        },
        containerColor = Ground,
    ) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp),
        ) {
            if (next != null) item { HeroCard(next, today) { onOpen(next.premium.key) } }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    people.forEach { name ->
                        FilterChip(
                            selected = who == name,
                            onClick = { who = name },
                            label = { Text(name, fontWeight = FontWeight.SemiBold) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Ink,
                                selectedLabelColor = Color.White,
                                containerColor = Color.White,
                            ),
                        )
                    }
                }
            }
            if (overdue.isNotEmpty()) {
                item { SectionHeader("Needs attention", null) }
                item { RowsCard(overdue, today, onOpen) }
            }
            months.forEach { (month, items) ->
                val unpaidTotal = items.filter { !it.paid }.sumOf { amountValue(it) }
                item { SectionHeader(Style.month(month.atDay(1)), if (unpaidTotal > 0) Parser.inr(unpaidTotal) else null) }
                item { RowsCard(items, today, onOpen) }
            }
            if (recentlyPaid.isNotEmpty()) {
                item { SectionHeader("Recently paid", null) }
                item { RowsCard(recentlyPaid, today, onOpen) }
            }
            if (all.isEmpty()) {
                item {
                    Text(
                        "No premiums found in the next year. Check that the calendar is syncing on this phone.",
                        color = Slate, modifier = Modifier.padding(top = 24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, total: String?) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 20.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFF334155), modifier = Modifier.weight(1f))
        if (total != null) Text(total, fontSize = 13.sp, color = Slate)
    }
}

@Composable
private fun RowsCard(items: kotlin.collections.List<Premium>, today: LocalDate, onOpen: (String) -> Unit) {
    Card {
        Column {
            items.forEachIndexed { i, p ->
                if (i > 0) HorizontalDivider(color = Color(0xFFEEF2F6))
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onOpen(p.key) }.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(10.dp).background(Color(Style.personColor(p.person)), CircleShape))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.plan, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${p.person} · ${Style.short(p.date)}", fontSize = 13.sp, color = Slate, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        if (p.amount != null) Text(p.amount, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        StatusChip(p, today)
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailScreen(p: Premium, today: LocalDate, askFirst: Boolean, onBack: () -> Unit, onSetPaid: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    var confirming by remember(p.key) { mutableStateOf(askFirst && !p.paid) }
    var showNumber by remember { mutableStateOf(false) }
    val days = Style.daysUntil(p.date, today)

    Scaffold(topBar = { Bar("Policy", onBack) }, containerColor = Ground) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Status
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Color(if (p.paid) Style.PAID else Style.urgency(days)), RoundedCornerShape(24.dp))
                    .padding(horizontal = 20.dp, vertical = 18.dp),
            ) {
                Text(
                    (if (p.paid) "Marked paid · due ${Style.short(p.date)}" else "Due ${Style.long(p.date)}").uppercase(),
                    color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp,
                )
                Text(
                    when {
                        p.paid -> "Paid"
                        days > 1 -> "$days days left"
                        else -> Style.bigLabel(days)
                    },
                    color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 40.sp,
                )
                Text(p.plan, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                if (p.person.isNotBlank()) Text(p.person, color = Color.White.copy(alpha = 0.9f), fontSize = 14.sp)
            }

            // Amount and progress
            Card {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Column(Modifier.weight(1f)) {
                            Text("Amount payable", fontSize = 13.sp, color = Slate)
                            Text(p.amount ?: "Not in description", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        p.progress?.let { (n, total) ->
                            Text("Premium $n of $total", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF334155))
                        }
                    }
                    p.progress?.let { (n, total) ->
                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.fillMaxWidth().height(6.dp).background(Line, RoundedCornerShape(3.dp))) {
                            Box(Modifier.fillMaxWidth(n.toFloat() / total).fillMaxHeight().background(Ink, RoundedCornerShape(3.dp)))
                        }
                    }
                }
            }

            // Actions
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!p.paid) {
                    Button(onClick = { confirming = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text("Mark as paid", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    OutlinedButton(onClick = { onSetPaid(false) }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text("Undo — mark as unpaid", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ink)
                    }
                }
                TextButton(onClick = { openInCalendar(ctx, p) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Open in Google Calendar", color = LinkBlue, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // Policy details: every "Label: value" line from the description.
            Card {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
                    Text("Policy details", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFF334155), modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
                    p.policyNumber?.let { number ->
                        DetailRow(
                            "Policy number",
                            if (showNumber) number else "•••• " + number.takeLast(4),
                            onClick = { showNumber = !showNumber },
                        )
                    }
                    p.details
                        .filterNot { it.first.contains("policy number", ignoreCase = true) }
                        .forEach { (label, value) ->
                            if (value.startsWith("http")) {
                                DetailRow(label, "Open", onClick = { openLink(ctx, value) }, link = true)
                            } else {
                                DetailRow(label, value)
                            }
                        }
                    if (p.lastPremiumCalculated && p.lastPremium != null) {
                        DetailRow("Last premium", Style.plain(p.lastPremium) + " (calculated)")
                    }
                    if (p.details.isEmpty()) {
                        Text("No details in the calendar description.", color = Slate, fontSize = 14.sp, modifier = Modifier.padding(vertical = 10.dp))
                    }
                }
            }

            // Placeholder until Drive upload ships.
            Card {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                    Text("Policy document", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text("Attaching a PDF or photo (saved to Drive) is coming in the next update.", fontSize = 13.sp, color = Slate)
                }
            }
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Mark as paid?", fontWeight = FontWeight.ExtraBold) },
            text = {
                Text(
                    "${p.plan}${if (p.person.isNotBlank()) " · " + p.person else ""} · ${Style.plain(p.date)}.\n\nThis updates the shared calendar, so the widget on every phone moves on to the next premium.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirming = false
                        onSetPaid(true)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(Style.PAID)),
                ) { Text("Mark paid", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel", color = Ink) } },
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String, onClick: (() -> Unit)? = null, link: Boolean = false) {
    HorizontalDivider(color = Color(0xFFEEF2F6))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Slate, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Text(
            value,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (link) LinkBlue else Ink,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun openInCalendar(ctx: Context, p: Premium) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setData(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, p.eventId))
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, p.instanceBegin)
    try {
        ctx.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(ctx, "No calendar app found", Toast.LENGTH_SHORT).show()
    }
}

private fun openLink(ctx: Context, url: String) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(ctx, "Can't open this link", Toast.LENGTH_SHORT).show()
    }
}

/** Notification and battery controls, tuned for Samsung's One UI. */
@Composable
private fun ReminderSettings() {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose { }
    }
    val notificationsOn = remember(tick) { Notifier.canPost(ctx) }
    val batteryOk = remember(tick) { Notifier.ignoresBatteryLimits(ctx) }
    Card {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Reminders", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(
                "A pop-up at 9 AM the day before a premium is due, and again on the day. The due-day one stays until the premium is marked paid.",
                fontSize = 13.sp, color = Slate,
            )
            SettingRow(
                label = "Notifications",
                state = if (notificationsOn) "On" else "Off",
                good = notificationsOn,
                action = "Settings",
            ) {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                ctx.startActivity(intent)
            }
            SettingRow(
                label = "Battery",
                state = if (batteryOk) "Unrestricted" else "Restricted",
                good = batteryOk,
                action = if (batteryOk) "Settings" else "Fix",
            ) {
                val intent = if (batteryOk) {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                } else {
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", ctx.packageName, null))
                }
                try {
                    ctx.startActivity(intent)
                } catch (e: ActivityNotFoundException) {
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
                }
            }
            OutlinedButton(
                onClick = {
                    val sample = CalendarRepo.build(
                        eventId = 0, begin = 0, date = LocalDate.now(),
                        title = "Sample Plan - Kelkar's Tracker",
                        description = "Yearly Premium: 10000",
                    )
                    if (Notifier.canPost(ctx)) {
                        Notifier.post(ctx, sample, dueToday = true, test = true)
                    } else {
                        Toast.makeText(ctx, "Turn notifications on first", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Send a test notification", color = Ink, fontWeight = FontWeight.SemiBold) }
            Text(
                "If it doesn't pop up: Settings › Notifications › App notifications › Kelkar's Tracker › Due today, and turn on Pop up. Also keep the app out of Sleeping apps in Battery settings.",
                fontSize = 12.sp, color = Slate,
            )
        }
    }
}

@Composable
private fun SettingRow(label: String, state: String, good: Boolean, action: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 14.sp, color = Slate, modifier = Modifier.weight(1f))
        Text(state, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (good) Color(Style.PAID) else Color(0xFFB91C1C))
        TextButton(onClick = onClick) { Text(action, color = LinkBlue, fontWeight = FontWeight.SemiBold) }
    }
}
