package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.*
import com.example.viewmodel.MusicViewModel

@Composable
fun DrawerContent(
    viewModel: MusicViewModel,
    onScanFeedback: (String) -> Unit,
    onCloseDrawer: () -> Unit
) {
    val context = LocalContext.current
    val sleepTimerRemainingSec by viewModel.sleepTimerRemainingSec.collectAsState()
    val linkedLyricsFolderCount by viewModel.linkedLyricsFolderCount.collectAsState()

    val linkFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.linkLyricsFolder(treeUri)
            onScanFeedback("Linked lyrics folder for local .lrc files")
            onCloseDrawer()
        }
    }

    var showHyperOsDialog by remember { mutableStateOf(false) }
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }

    if (showHyperOsDialog) {
        AlertDialog(
            onDismissRequest = { showHyperOsDialog = false },
            title = { Text("HyperOS / POCO Background Playback") },
            text = {
                Text(
                    "To ensure uninterrupted background playback and lock-screen controls on POCO X6 Neo (HyperOS):\n\n" +
                        "1. Open App Info -> Battery saver -> Select 'No restrictions'.\n" +
                        "2. Open App Info -> Enable 'Autostart'.\n" +
                        "3. In Recents, pull down or lock the i Music card so HyperOS does not kill playback.",
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showHyperOsDialog = false
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                    }
                    context.startActivity(intent)
                }) {
                    Text("Open App Info", color = AccentPink)
                }
            },
            dismissButton = {
                TextButton(onClick = { showHyperOsDialog = false }) {
                    Text("Close", color = TextSecondaryGrey)
                }
            }
        )
    }

    if (showSleepTimerDialog) {
        SleepTimerDialog(
            remainingSec = sleepTimerRemainingSec,
            onSelectMinutes = { mins ->
                viewModel.startSleepTimer(mins)
                showSleepTimerDialog = false
                onScanFeedback(if (mins > 0) "Sleep timer set for $mins min" else "Sleep timer turned off")
            },
            onDismiss = { showSleepTimerDialog = false }
        )
    }

    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            title = { Text("i Music") },
            text = {
                Text(
                    "Funtouch OS 9 style local music player built with Jetpack Compose, Room, MediaStore, and Media3 ExoPlayer.\n\n" +
                        "Supports synced .lrc lyrics, album-tinted mini player, background playback, and Bluetooth/headset media controls."
                )
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) {
                    Text("OK", color = AccentPink)
                }
            }
        )
    }

    ModalDrawerSheet(
        drawerContainerColor = Color.White,
        modifier = Modifier.widthIn(max = 300.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(AccentPink)
                .statusBarsPadding()
                .padding(24.dp)
        ) {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(44.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "i Music",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Text(
                text = "Local Music Player",
                fontSize = 13.sp,
                color = Color.White.copy(alpha = 0.85f)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        NavigationDrawerItem(
            icon = { Icon(Icons.Default.Refresh, contentDescription = null) },
            label = { Text("Scan local music") },
            selected = false,
            onClick = {
                viewModel.scanMusic { count ->
                    onScanFeedback("Scanned $count songs")
                }
                onCloseDrawer()
            },
            modifier = Modifier.testTag("drawer_scan_music")
        )

        NavigationDrawerItem(
            icon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
            label = {
                val suffix = if (linkedLyricsFolderCount > 0) " ($linkedLyricsFolderCount linked)" else ""
                Text("Link lyrics folder$suffix")
            },
            selected = false,
            onClick = { linkFolderLauncher.launch(null) },
            modifier = Modifier.testTag("drawer_link_lyrics_folder")
        )

        NavigationDrawerItem(
            icon = { Icon(Icons.Default.Timer, contentDescription = null) },
            label = {
                val labelText = sleepTimerRemainingSec?.let {
                    "Sleep timer (${formatTime(it * 1000L)})"
                } ?: "Sleep timer"
                Text(labelText)
            },
            selected = false,
            onClick = { showSleepTimerDialog = true },
            modifier = Modifier.testTag("drawer_sleep_timer")
        )

        NavigationDrawerItem(
            icon = { Icon(Icons.Default.PhoneAndroid, contentDescription = null) },
            label = { Text("HyperOS Battery & Autostart") },
            selected = false,
            onClick = { showHyperOsDialog = true },
            modifier = Modifier.testTag("drawer_hyperos_guide")
        )

        NavigationDrawerItem(
            icon = { Icon(Icons.Default.Info, contentDescription = null) },
            label = { Text("About i Music") },
            selected = false,
            onClick = { showAboutDialog = true },
            modifier = Modifier.testTag("drawer_about")
        )

        Spacer(modifier = Modifier.weight(1f))
        Spacer(modifier = Modifier.navigationBarsPadding())
    }
}
