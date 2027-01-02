package de.openmail.mail

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.rememberUpdatedState
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.view.WindowCompat
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.padding
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Das in der App gewählte Schema (hell oder dunkel). Ansichten außerhalb von Compose (HTML-Mail) richten sich danach. */
val LocalDarkTheme = staticCompositionLocalOf { false }

class MainActivity : ComponentActivity() {
    private val vm: MailViewModel by viewModels()

    /** Android 13+: Berechtigung für Benachrichtigungen. Ergebnis geht an die Einstellungen (Schalter bleibt bei Ablehnung aus). */
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && Notifications.canNotify(this)) vm.enableNotifications() else vm.notificationsDenied()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keine Bildschirmfotos, Bildschirmaufnahmen oder Vorschau in der Übersicht der letzten Apps.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            val state by vm.state.collectAsStateWithLifecycle()
            val dark = AppSettings.useDark(state.settings.theme, isSystemInDarkTheme())
            // Symbole der Statusleiste passend zum gewählten Schema, nicht zu dem des Geräts.
            LaunchedEffect(dark) { WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !dark }
            CompositionLocalProvider(LocalDarkTheme provides dark) {
                MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                    App(vm, ::toggleNotifications)
                }
            }
        }
        if (savedInstanceState == null) handleOpen(intent)
    }

    /** Tipp auf die Meldung „Update verfügbar“. Der Zusatz enthält nur dieses eine Wort, nie Mail-Daten. */
    private fun handleOpen(intent: Intent?): Boolean {
        if (intent?.getStringExtra(Notifications.EXTRA_OPEN) != Notifications.OPEN_UPDATES) return false
        vm.openUpdates()
        return true
    }

    /** Tippen auf eine Benachrichtigung: die App läuft schon (singleTop), Liste auffrischen. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!handleOpen(intent)) vm.onReopened()
    }

    /** Zurück aus den Android-Einstellungen: Schalter und Berechtigung neu lesen. */
    override fun onResume() {
        super.onResume()
        vm.refreshSettings()
    }

    private fun toggleNotifications(on: Boolean) {
        if (!on) return vm.disableNotifications()
        val needsAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        when {
            needsAsk -> notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            Notifications.canNotify(this) -> vm.enableNotifications()
            else -> vm.notificationsDenied()
        }
    }
}

@Composable
private fun App(vm: MailViewModel, onToggleNotifications: (Boolean) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    LaunchedEffect(Unit) {
        vm.events.collect { event ->
            try {
                when (event) {
                    is UiEvent.OpenUrl -> context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(event.url)))
                    is UiEvent.InstallApk -> {
                        if (!context.packageManager.canRequestPackageInstalls()) {
                            // Einmalige Erlaubnis in den Android-Einstellungen. Danach erneut auf Installieren tippen.
                            context.startActivity(
                                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
                            )
                            // In eigener Coroutine, sonst blockiert die Meldung den Sammler der weiteren Ereignisse.
                            scope.launch { snackbar.showSnackbar("Bitte Installieren aus dieser App erlauben und dann erneut tippen") }
                        } else {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW)
                                    .setDataAndType(event.uri, "application/vnd.android.package-archive")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                            )
                        }
                    }
                    is UiEvent.OpenAttachment -> context.startActivity(
                        Intent(Intent.ACTION_VIEW)
                            .setDataAndType(event.uri, event.mime)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    )
                    is UiEvent.Deleted -> scope.launch {
                        // Eine neue Meldung ersetzt die alte, sonst warten Meldungen hintereinander.
                        snackbar.currentSnackbarData?.dismiss()
                        val result = snackbar.showSnackbar(
                            event.text,
                            actionLabel = if (event.undoable) "Rückgängig" else null,
                            duration = SnackbarDuration.Long,
                        )
                        if (result == SnackbarResult.ActionPerformed) vm.undoDelete()
                    }
                    UiEvent.DismissUndo -> snackbar.currentSnackbarData?.dismiss()
                }
            } catch (e: ActivityNotFoundException) {
                vm.clearMessage()
                scope.launch { snackbar.showSnackbar("Keine App zum Öffnen gefunden") }
            }
        }
    }
    LaunchedEffect(state.error, state.info) {
        val text = state.error ?: state.info
        if (text != null) {
            snackbar.showSnackbar(text)
            vm.clearMessage()
        }
    }

    val screen = state.screen
    val onMessages = screen is Screen.Messages
    BackHandler(enabled = screen !is Screen.Login && !(onMessages && !state.selection.active)) { vm.back() }
    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }

    // Das seitliche Menü gehört zur Startansicht: Tippen auf das Symbol und Wischen von links öffnen es.
    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = onMessages && !state.selection.active,
        drawerContent = {
            // Immer mit Inhalt, auch beim Login: ein Menü ohne Breite öffnet sich sonst beim ersten Erscheinen von selbst.
            DrawerContent(
                state,
                onBox = { box -> scope.launch { drawerState.close() }; vm.selectBox(box) },
                onSettings = { scope.launch { drawerState.close() }; vm.openSettings() },
                onLogout = { scope.launch { drawerState.close() }; vm.logout() },
            )
        },
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            floatingActionButton = {
                if (onMessages && !state.selection.active) {
                    FloatingActionButton(onClick = { vm.compose() }) { Icon(Icons.Default.Add, "Neue Nachricht") }
                }
            },
        ) { padding ->
            val modifier = Modifier.padding(padding)
            when (screen) {
                Screen.Login -> LoginScreen(state, vm, modifier)
                Screen.Messages -> MailHome(state, vm, onMenu = { scope.launch { drawerState.open() } }, modifier = modifier)
                is Screen.Reading -> ReadingScreen(state, vm, modifier)
                is Screen.Composing -> ComposeScreen(screen.draft, state, vm, modifier)
                Screen.Settings -> SettingsScreen(state, vm, onToggleNotifications, modifier)
                Screen.Unread -> UnreadScreen(state, vm, modifier)
            }
        }
    }
}
