package com.condense.share

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.condense.CondenseApp
import com.condense.MainActivity
import com.condense.auth.Auth
import com.condense.data.CondenseResult
import com.condense.data.Prefs
import com.condense.data.ThemeMode
import com.condense.notify.Notify
import com.condense.ui.CondenseTheme
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch

class ShareActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sharedText = intent?.getStringExtra(Intent.EXTRA_TEXT)?.let(::extractUrl)
        setContent {
            val ctx = LocalContext.current
            val theme by Prefs.theme(ctx).collectAsState(initial = ThemeMode.SYSTEM)
            CondenseTheme(mode = theme) {
                ShareSheet(
                    initialUrl = sharedText,
                    onTapDetail = { entryId ->
                        val i = Intent(this, MainActivity::class.java).apply {
                            putExtra(MainActivity.EXTRA_OPEN_ENTRY, entryId)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        startActivity(i)
                        finish()
                    },
                    onDismiss = { finish() },
                )
            }
        }
    }

    private fun extractUrl(s: String?): String? {
        if (s.isNullOrBlank()) return null
        return Regex("""https?://\S+""").find(s)?.value
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareSheet(
    initialUrl: String?,
    onTapDetail: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val signedIn by Auth.uid.collectAsState()

    var state by remember { mutableStateOf<ShareState>(ShareState.Loading) }

    val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { /* no-op */ }

    LaunchedEffect(initialUrl, signedIn) {
        if (initialUrl == null) { state = ShareState.Error("No URL found in share."); return@LaunchedEffect }
        if (signedIn == null) { state = ShareState.NeedSignIn; return@LaunchedEffect }
        state = ShareState.Loading
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !Notify.hasPermission(ctx)) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // Run the condense in app scope so it survives sheet dismissal.
        // We only AWAIT the result here; if sheet is dismissed, the await is cancelled
        // but the underlying job keeps running, completes, and fires its own notification.
        val deferred = CondenseApp.instance.startCondense(initialUrl)
        try {
            val (entryId, cr) = deferred.await()
            state = ShareState.Ready(entryId, cr)
        } catch (t: Throwable) {
            // Only surface error to UI if the failure was the job itself (not our await being cancelled)
            if (deferred.isCompleted) {
                state = ShareState.Error(t.message ?: "Failed to condense")
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 18.dp).fillMaxWidth()) {
            when (val s = state) {
                ShareState.Loading -> LoadingBlock()
                ShareState.NeedSignIn -> NeedSignInBlock(onSignIn = {
                    scope.launch {
                        runCatching { Auth.signInWithGoogle(ctx) }.onFailure { state = ShareState.Error(it.message ?: "Sign-in failed") }
                    }
                })
                is ShareState.Ready -> ReadyBlock(
                    cr = s.cr,
                    onOpenApp = { onTapDetail(s.entryId) },
                )
                is ShareState.Error -> ErrorBlock(msg = s.msg, onDismiss = onDismiss)
            }
        }
    }
}

@Composable
private fun LoadingBlock() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp)) }
        Spacer(Modifier.width(12.dp))
        Column {
            Text("Condensing…", style = MaterialTheme.typography.titleMedium)
            Text("Reading the article", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.weight(1f))
        CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(22.dp))
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun NeedSignInBlock(onSignIn: () -> Unit) {
    Column {
        Text("Sign in to Condense", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text("One-time. Your summaries sync to your account.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(18.dp))
        Button(onClick = onSignIn, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("Continue with Google")
        }
    }
}

@Composable
private fun ReadyBlock(
    cr: CondenseResult,
    onOpenApp: () -> Unit,
) {
    Column {
        // Source header
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(model = cr.favicon, contentDescription = null, modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)))
            Spacer(Modifier.width(8.dp))
            Text(Uri.parse(cr.url).host.orEmpty(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (cr.cached) {
                Spacer(Modifier.width(8.dp))
                Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text("cached", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(cr.title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
        Spacer(Modifier.height(14.dp))

        // Nuke summary only
        val text = cr.nuke.ifBlank { cr.tldr }
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(16.dp)
        ) {
            Text(
                text,
                fontSize = 19.sp,
                lineHeight = 27.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        Spacer(Modifier.height(14.dp))
        FilledTonalButton(
            onClick = onOpenApp,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            Icon(Icons.Default.OpenInFull, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Open in Condense", style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun ErrorBlock(msg: String, onDismiss: () -> Unit) {
    Column {
        Text("Couldn't condense", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(6.dp))
        Text(msg, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))
        Row { Spacer(Modifier.weight(1f)); TextButton(onClick = onDismiss) { Text("Dismiss") } }
    }
}

private sealed interface ShareState {
    data object Loading : ShareState
    data object NeedSignIn : ShareState
    data class Ready(val entryId: String, val cr: CondenseResult) : ShareState
    data class Error(val msg: String) : ShareState
}
