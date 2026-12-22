package com.perfiles.uso

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private enum class Tab { HOY, DATOS, AJUSTES, PERMISOS }

private val Soft = RoundedCornerShape(16.dp)
private val CardShape = RoundedCornerShape(22.dp)

/** Estado de los permisos, leído de nuevo cada vez que la persona vuelve a la app. */
private data class Permisos(val usage: Boolean, val battery: Boolean, val reminders: Boolean, val counter: Boolean?) {
    val missing get() = listOf(usage, battery, reminders, counter ?: true).count { !it }
    val total get() = if (counter == null) 3 else 4
}

@OptIn(ExperimentalMaterial3Api::class)
class MainActivity : ComponentActivity() {
    private var resumes by mutableIntStateOf(0)
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { resumes++ }
    private var notifRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val store = Store(this)
        setContent {
            PerfilesTheme {
                var consent by remember { mutableStateOf(store.consentGiven) }
                var left by remember { mutableStateOf(store.left) }
                if (left) {
                    ExitScreen(store)
                } else if (!consent) {
                    ConsentScreen { notifications ->
                        store.consentGiven = true
                        store.consentNotifications = notifications
                        Scheduler.start(this)
                        if (Build.VERSION.SDK_INT >= 33) requestReminders()
                        consent = true
                    }
                } else {
                    App(store, onLeave = { left = true })
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumes++
        val store = Store(this)
        if (store.consentGiven && !store.left) Scheduler.checkUpdate(this)
    }

    /** La primera vez pide el permiso del sistema; si ya se negó, abre los ajustes de notificaciones de la app. */
    private fun requestReminders() {
        if (Build.VERSION.SDK_INT >= 33 && !notifRequested &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifRequested = true
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    private fun openUsageAccess() = startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))

    private fun openBattery() =
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))

    private fun openNotificationAccess() = startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))

    private fun readPermisos(store: Store) = Permisos(
        usage = hasUsageAccess(this),
        battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
        reminders = NotificationManagerCompat.from(this).areNotificationsEnabled(),
        counter = if (store.consentNotifications) {
            NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        } else null,
    )

    // ---------- Después de salir del estudio ----------

    /**
     * Android no deja que una app cambie los ajustes de seguridad de otras apps ni Play Protect,
     * así que cada paso abre el ajuste exacto para que la persona lo cambie.
     */
    @Composable
    private fun ExitScreen(store: Store) {
        var pending by remember { mutableIntStateOf(store.pendingDays) }
        LaunchedEffect(resumes) {
            while (true) {
                pending = store.pendingDays
                if (pending == 0) break
                kotlinx.coroutines.delay(2_000)
            }
        }
        Scaffold(
            topBar = {
                TopBar("Perfiles de uso", navigationIcon = { Box(Modifier.padding(start = 12.dp, end = 4.dp)) { Logo() } })
            },
            containerColor = MaterialTheme.colorScheme.background,
        ) { padding ->
            Page(padding) {
                Surface(
                    color = if (pending == 0) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = if (pending == 0) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                    shape = Soft,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (pending == 0) Icon(Icons.Default.Check, null, modifier = Modifier.size(18.dp))
                        else CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            if (pending == 0) "Saliste del estudio. La app ya no registra nada."
                            else "Saliste del estudio. Enviando tus últimos días…",
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                }
                Section("Deja tu teléfono como estaba") {
                    Muted("Android no deja que una app cambie estos ajustes sola. Cada botón te lleva directo al lugar.")
                    val source = remember { installSource() }
                    if (source != null) {
                        val (pkg, app) = source
                        ExitStep(
                            1, "Quitar a $app el permiso de instalar apps",
                            "Instalaste esta app desde $app y para eso le diste permiso de instalar apps. Apágalo en \"Permitir de esta fuente\".",
                        ) {
                            Button(onClick = { openInstallSetting(pkg) }, shape = Soft) { Text("Abrir ajuste de $app") }
                            OutlinedButton(onClick = ::openInstallSources, shape = Soft) { Text("Ver otras apps") }
                        }
                    } else {
                        ExitStep(
                            1, "Quitar el permiso de instalar apps",
                            "Lo activaste en la app desde donde instalaste esta (WhatsApp, el navegador si usaste el QR, o Archivos). Apágalo en \"Permitir de esta fuente\".",
                        ) {
                            Button(onClick = ::openWhatsAppInstallSetting, shape = Soft) { Text("Abrir ajuste de WhatsApp") }
                            OutlinedButton(onClick = ::openInstallSources, shape = Soft) { Text("Ver otras apps (Chrome, Archivos)") }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    ExitStep(
                        2, "Volver a activar Play Protect",
                        "Si lo pausaste al instalar, enciende \"Analizar apps con Play Protect\".",
                    ) {
                        Button(onClick = ::openPlayProtect, shape = Soft) { Text("Abrir Play Protect") }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    ExitStep(
                        3, "Desinstalar Perfiles de uso",
                        "Al desinstalarla se quitan solos el acceso a uso, el permiso de funcionar de noche (batería) y el de notificaciones.",
                    ) {
                        Button(onClick = ::uninstallSelf, enabled = pending == 0, shape = Soft) { Text("Desinstalar") }
                        if (pending > 0) Muted("Se activa cuando terminen de enviarse tus últimos días. Necesita internet.")
                    }
                }
            }
        }
    }

    @Composable
    private fun ExitStep(n: Int, title: String, detail: String, actions: @Composable ColumnScope.() -> Unit) {
        Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(28.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text("$n", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Muted(detail)
                actions()
            }
        }
    }

    private fun installed(pkg: String) =
        runCatching { packageManager.getPackageInfo(pkg, 0) }.isSuccess

    private fun tryStart(vararg intents: Intent) {
        for (i in intents) {
            try {
                startActivity(i)
                return
            } catch (e: Exception) {
                // ActivityNotFound o SecurityException: se prueba la siguiente opción
            }
        }
    }

    /**
     * App que hizo la instalación (WhatsApp, Chrome, Archivos…), según Android 11 o más nuevo.
     * Si se actualizó desde otra app, Android guarda la última.
     */
    private fun installSource(): Pair<String, String>? {
        if (Build.VERSION.SDK_INT < 30) return null
        val pkg = runCatching { packageManager.getInstallSourceInfo(packageName).initiatingPackageName }.getOrNull()
            ?: return null
        val sistema = setOf(
            packageName, "com.android.vending", "com.android.shell",
            "com.google.android.packageinstaller", "com.android.packageinstaller",
        )
        if (pkg in sistema) return null
        val app = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }
            .getOrNull() ?: return null
        return pkg to app
    }

    private fun openInstallSetting(pkg: String) = tryStart(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$pkg")),
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
    )

    /** "Instalar apps desconocidas" de WhatsApp (o WhatsApp Business); si no está, la lista completa. */
    private fun openWhatsAppInstallSetting() {
        val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull(::installed)
        if (pkg == null) openInstallSources() else openInstallSetting(pkg)
    }

    private fun openInstallSources() = tryStart(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
        Intent(Settings.ACTION_SECURITY_SETTINGS),
    )

    /** Ajustes de Play Protect; si el teléfono no los expone, se abre Play Store (menú del perfil › Play Protect). */
    private fun openPlayProtect() = tryStart(
        Intent().setClassName("com.google.android.gms", "com.google.android.gms.security.settings.VerifyAppsSettingsActivity"),
        Intent("com.google.android.gms.settings.VERIFY_APPS_SETTINGS"),
        packageManager.getLaunchIntentForPackage("com.android.vending") ?: Intent(Settings.ACTION_SECURITY_SETTINGS),
    )

    private fun uninstallSelf() = tryStart(
        Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
    )

    // ---------- Piezas comunes ----------

    @Composable
    private fun Logo() {
        Row(
            Modifier
                .size(34.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(11.dp))
                .padding(horizontal = 7.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            listOf(9, 16, 6).forEach { h ->
                Box(Modifier.width(5.dp).height(h.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(3.dp)))
            }
        }
    }

    /** Barra superior en el crema de las tarjetas, con una línea fina debajo. */
    @Composable
    private fun TopBar(
        title: String,
        navigationIcon: @Composable () -> Unit,
        actions: @Composable RowScope.() -> Unit = {},
    ) {
        Column {
            TopAppBar(
                title = { Text(title, style = MaterialTheme.typography.titleLarge) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                navigationIcon = navigationIcon,
                actions = actions,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }

    @Composable
    private fun Page(padding: PaddingValues, content: @Composable ColumnScope.() -> Unit) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }

    @Composable
    private fun Section(title: String? = null, icon: ImageVector? = null, content: @Composable ColumnScope.() -> Unit) {
        Card(
            Modifier.fillMaxWidth(),
            shape = CardShape,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (title != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (icon != null) Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Text(title, style = MaterialTheme.typography.titleMedium)
                    }
                }
                content()
            }
        }
    }

    @Composable
    private fun Bullet(text: String) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("•", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text(text, style = MaterialTheme.typography.bodyLarge)
        }
    }

    @Composable
    private fun Muted(text: String) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    @Composable
    private fun copyCode(store: Store): () -> Unit {
        val clipboard = LocalClipboardManager.current
        return {
            clipboard.setText(AnnotatedString(store.participantId))
            Toast.makeText(this, "Código copiado", Toast.LENGTH_SHORT).show()
        }
    }

    @Composable
    private fun CodeBox(store: Store) {
        val copy = copyCode(store)
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background, RoundedCornerShape(12.dp))
                .padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                store.participantId,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = copy) { Text("Copiar") }
        }
    }

    // ---------- Consentimiento ----------

    @Composable
    private fun ConsentScreen(onAccept: (Boolean) -> Unit) {
        var notifications by remember { mutableStateOf(false) }
        var accepted by remember { mutableStateOf(false) }
        Scaffold(
            topBar = {
                TopBar("Perfiles de uso", navigationIcon = { Box(Modifier.padding(start = 12.dp, end = 4.dp)) { Logo() } })
            },
            containerColor = MaterialTheme.colorScheme.background,
        ) { padding ->
            Page(padding) {
                Text("Gracias por participar", style = MaterialTheme.typography.headlineMedium)
                Muted(
                    "Este estudio académico agrupa a personas según cómo usan su teléfono. " +
                        "Antes de empezar, esto es lo que necesitas saber."
                )
                Section("Qué guarda la app", Icons.Default.Check) {
                    Bullet("Cuánto usas el teléfono y a qué horas")
                    Bullet("Cuántas veces lo desbloqueas")
                    Bullet("Tiempo por tipo de app (redes, juegos, video…)")
                    Bullet("Batería, carga y cuántas apps tienes")
                }
                Section("Qué nunca guarda", Icons.Default.Lock) {
                    Bullet("Mensajes, contactos ni fotos")
                    Bullet("Lo que ves en internet ni tu ubicación")
                    Bullet("Los nombres de tus apps: se cambian por categorías dentro de tu teléfono")
                }
                Section("Qué te pedimos", Icons.Default.Info) {
                    Bullet("Un cuestionario de personalidad al inicio (5 min)")
                    Bullet("Dos preguntas cortas cada noche")
                    Bullet("Usar tu teléfono como siempre")
                    Muted(
                        "Te identificas con un código al azar, no con tu nombre. " +
                            "Puedes pausar o salir del estudio cuando quieras. Lo que envías se guarda y se publica tal como está " +
                            "(con tu código, las fechas y el modelo de tu teléfono, nunca tu nombre) en el repositorio público del estudio, " +
                            "para que otras personas puedan repetirlo."
                    )
                }
                Section {
                    Row(Modifier.clickable { notifications = !notifications }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Contar mis notificaciones", style = MaterialTheme.typography.titleSmall)
                            Muted("Opcional. Solo cuenta cuántas llegan; nunca las lee.")
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(notifications, { notifications = it })
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clickable { accepted = !accepted },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(accepted, { accepted = it })
                    Text("Leí todo y acepto participar", style = MaterialTheme.typography.bodyLarge)
                }
                Button(
                    onClick = { onAccept(notifications) },
                    enabled = accepted,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = Soft,
                ) { Text("Comenzar") }
            }
        }
    }

    // ---------- App con pestañas ----------

    @Composable
    private fun App(store: Store, onLeave: () -> Unit) {
        var tab by remember { mutableStateOf(Tab.HOY) }
        val permisos = remember(resumes) { readPermisos(store) }
        var paused by remember { mutableStateOf(store.paused) }
        BackHandler(enabled = tab != Tab.HOY) { tab = if (tab == Tab.PERMISOS) Tab.AJUSTES else Tab.HOY }

        Scaffold(
            topBar = {
                when (tab) {
                    Tab.AJUSTES, Tab.PERMISOS -> TopBar(
                        if (tab == Tab.AJUSTES) "Ajustes" else "Permisos",
                        navigationIcon = {
                            IconButton(onClick = { tab = if (tab == Tab.PERMISOS) Tab.AJUSTES else Tab.HOY }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver")
                            }
                        },
                    )
                    else -> TopBar(
                        "Perfiles de uso",
                        navigationIcon = { Box(Modifier.padding(start = 12.dp, end = 4.dp)) { Logo() } },
                        actions = {
                            IconButton(
                                onClick = { tab = Tab.AJUSTES },
                                colors = IconButtonDefaults.iconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.background,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                            ) { Icon(Icons.Default.Settings, "Ajustes") }
                        },
                    )
                }
            },
            bottomBar = {
                if (tab == Tab.HOY || tab == Tab.DATOS) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.background)
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TabButton("Hoy", Icons.Default.Home, tab == Tab.HOY) { tab = Tab.HOY }
                        TabButton("Mis datos", Icons.AutoMirrored.Filled.List, tab == Tab.DATOS) { tab = Tab.DATOS }
                    }
                }
            },
            containerColor = MaterialTheme.colorScheme.background,
        ) { padding ->
            when (tab) {
                Tab.HOY -> TodayTab(padding, store, permisos, paused)
                Tab.DATOS -> DataTab(padding)
                Tab.AJUSTES -> SettingsTab(
                    padding, store, permisos, paused,
                    onPause = { paused = it; store.paused = it },
                    onShowPermisos = { tab = Tab.PERMISOS },
                    onLeave = onLeave,
                )
                Tab.PERMISOS -> PermisosTab(padding, permisos)
            }
        }
    }

    @Composable
    private fun RowScope.TabButton(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
        val colors = MaterialTheme.colorScheme
        Surface(
            onClick = onClick,
            modifier = Modifier.weight(1f).height(48.dp),
            shape = Soft,
            color = if (selected) colors.surface else Color.Transparent,
            contentColor = if (selected) colors.onSurface else colors.onSurfaceVariant,
            shadowElevation = if (selected) 1.dp else 0.dp,
        ) {
            Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.labelLarge)
            }
        }
    }

    // ---------- Hoy ----------

    @Composable
    private fun TodayTab(padding: PaddingValues, store: Store, permisos: Permisos, paused: Boolean) {
        var bfi2Done by remember { mutableStateOf(store.bfi2Done) }
        Page(padding) {
            Greeting(permisos.missing, paused)
            UpdateCard()
            if (permisos.missing > 0) Setup(store, permisos)
            if (!bfi2Done) Questionnaire(store, onDone = { store.bfi2Done = true; bfi2Done = true })
            DailyQuestion(store)
        }
    }

    /** Aviso de versión nueva: la primera vez pide el permiso de instalar actualizaciones. */
    @Composable
    private fun UpdateCard() {
        val ctx = this@MainActivity
        var later by remember { mutableStateOf(false) }
        val listo = remember(resumes) { Updater.ready(ctx) }
        val permitido = remember(resumes) { Updater.canInstall(ctx) }
        if (listo == null || later) return
        val colors = MaterialTheme.colorScheme
        Card(
            Modifier.fillMaxWidth(),
            shape = CardShape,
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            border = BorderStroke(2.dp, colors.primary),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier.size(40.dp).background(colors.secondaryContainer, RoundedCornerShape(20.dp)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Default.KeyboardArrowDown, null, tint = colors.primary) }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Hay una versión nueva", style = MaterialTheme.typography.titleMedium)
                    Muted(
                        if (permitido) "Ya está descargada. Toca Actualizar y confirma en la ventana de Android."
                        else "Trae mejoras para el estudio. La primera vez, Android te pedirá permitir que esta app instale sus propias actualizaciones. Solo hay que hacerlo una vez.",
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (Updater.canInstall(ctx)) {
                                try {
                                    Updater.install(ctx)
                                } catch (e: Exception) {
                                    Toast.makeText(ctx, "No se pudo abrir la actualización. Inténtalo de nuevo más tarde.", Toast.LENGTH_LONG).show()
                                }
                            } else Updater.openInstallPermission(ctx)
                        }, shape = Soft) { Text(if (permitido) "Actualizar" else "Permitir y actualizar") }
                        if (permitido) OutlinedButton(onClick = { later = true }, shape = Soft) { Text("Más tarde") }
                    }
                }
            }
        }
    }

    /** Saludo con la fecha, como un widget, y una etiqueta con el estado de la app. */
    @Composable
    private fun Greeting(missing: Int, paused: Boolean) {
        val colors = MaterialTheme.colorScheme
        val now = LocalDateTime.now()
        val hello = when (now.hour) {
            in 5..11 -> "Buenos días"
            in 12..18 -> "Buenas tardes"
            else -> "Buenas noches"
        }
        val es = Locale("es")
        val day = now.format(DateTimeFormatter.ofPattern("EEEE d", es)).replaceFirstChar { it.titlecase(es) }
        val month = now.format(DateTimeFormatter.ofPattern("'de' MMMM", es))
        val ok = missing == 0 && !paused
        val pill = when {
            paused -> "En pausa: reanúdala en Ajustes"
            missing == 1 -> "Te falta 1 paso"
            missing > 1 -> "Te faltan $missing pasos"
            else -> "Todo listo, la app registra sola"
        }
        Card(
            Modifier.fillMaxWidth(),
            shape = CardShape,
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Box(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp)) {
                    Muted(hello)
                    Text(day, style = MaterialTheme.typography.displaySmall)
                    Muted(month)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier
                            .background(if (ok) colors.secondaryContainer else colors.tertiaryContainer, RoundedCornerShape(20.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val tint = if (ok) colors.onSecondaryContainer else colors.onTertiaryContainer
                        Icon(if (ok) Icons.Default.Check else Icons.Default.Warning, null, tint = tint, modifier = Modifier.size(16.dp))
                        Text(pill, style = MaterialTheme.typography.labelMedium, color = tint)
                    }
                }
            }
        }
    }

    @Composable
    private fun Setup(store: Store, permisos: Permisos) {
        Section("Prepara tu teléfono") {
            Text(
                buildAnnotatedString {
                    append("Toca ")
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Activar") }
                    append(": se abre Ajustes. Busca ")
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Perfiles de uso") }
                    append(", enciéndelo y vuelve atrás.")
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Step(1, "Acceso a datos de uso", "Permite medir cuánto usas cada tipo de app.", permisos.usage, ::openUsageAccess)
            Step(2, "Funcionar de noche", "Evita que Android cierre la app.", permisos.battery, ::openBattery)
            Step(3, "Recordatorio de la noche", "Te avisa cuando toca responder.", permisos.reminders, ::requestReminders)
            if (permisos.counter != null) {
                Step(4, "Contar notificaciones", "Solo cuenta cuántas llegan; nunca las lee.", permisos.counter, ::openNotificationAccess)
            }
            Text(
                "En Xiaomi, Huawei, Oppo o Samsung activa también el inicio automático en Ajustes › Batería.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    @Composable
    private fun Step(n: Int, title: String, detail: String, done: Boolean, onFix: () -> Unit) {
        val colors = MaterialTheme.colorScheme
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).background(if (done) colors.secondaryContainer else colors.tertiaryContainer, RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (done) Icon(Icons.Default.Check, null, tint = colors.onSecondaryContainer, modifier = Modifier.size(18.dp))
                else Text("$n", color = colors.onTertiaryContainer, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(if (done) "Listo" else detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (!done) {
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onFix,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = colors.primaryContainer,
                        contentColor = colors.onPrimaryContainer,
                    ),
                ) { Text("Activar") }
            }
        }
    }

    @Composable
    private fun Questionnaire(store: Store, onDone: () -> Unit) {
        val copy = copyCode(store)
        Section("Cuestionario inicial") {
            Text(
                "30 frases sobre tu forma de ser, unos 5 minutos. Te pedirá tu código de participante.",
                style = MaterialTheme.typography.bodyLarge,
            )
            if (BuildConfig.BFI2_URL.isNotEmpty()) {
                Button(onClick = {
                    copy()
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.BFI2_URL)))
                }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = Soft) { Text("Copiar código y abrir cuestionario") }
            } else {
                CodeBox(store)
                Muted("El enlace al cuestionario te lo da el equipo del estudio.")
            }
            TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Ya lo respondí") }
        }
    }

    @Composable
    private fun RowScope.Choice(label: String, selected: Boolean, onClick: () -> Unit) {
        val padding = PaddingValues(horizontal = 4.dp, vertical = 10.dp)
        val shape = RoundedCornerShape(14.dp)
        if (selected) Button(onClick, Modifier.weight(1f), shape = shape, contentPadding = padding) { Text(label, maxLines = 1) }
        else OutlinedButton(
            onClick, Modifier.weight(1f), shape = shape, contentPadding = padding,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline),
        ) { Text(label, maxLines = 1) }
    }

    @Composable
    private fun DailyQuestion(store: Store) {
        val today = LocalDate.now()
        var answered by remember { mutableStateOf(store.dailyAnswer(today).first != null) }
        var cumplimiento by remember { mutableIntStateOf(0) }
        var puntual by remember { mutableStateOf<String?>(null) }
        Section("¿Cómo te fue hoy?") {
            if (answered) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.secondary)
                    Text("Ya respondiste hoy. ¡Gracias! Mañana habrá otra.", style = MaterialTheme.typography.bodyLarge)
                }
                return@Section
            }
            Text("¿Cuánto de lo que planeaste lograste hacer?", style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..5).forEach { v -> Choice("$v", cumplimiento == v) { cumplimiento = v } }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Nada", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Todo", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(4.dp))
            Text("¿Llegaste a tiempo a tus compromisos?", style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("si" to "Sí", "no" to "No", "na" to "No tuve").forEach { (k, label) ->
                    Choice(label, puntual == k) { puntual = k }
                }
            }
            Button(
                enabled = cumplimiento > 0 && puntual != null,
                onClick = {
                    store.saveDailyAnswer(today, cumplimiento, puntual!!)
                    answered = true
                },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = Soft,
            ) { Text("Guardar respuesta") }
        }
    }

    // ---------- Mis datos ----------

    private enum class Vista { AYER, SEMANA }

    /**
     * Versión "completa": selector entre el día de ayer y la semana anterior.
     * Versión "semanal": solo la semana anterior, para no influir en el uso del día a día.
     */
    @Composable
    private fun DataTab(padding: PaddingValues) {
        var vista by remember { mutableStateOf(if (BuildConfig.VISTA_DIARIA) Vista.AYER else Vista.SEMANA) }
        Page(padding) {
            if (BuildConfig.VISTA_DIARIA) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, Soft)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    VistaButton("Ayer", vista == Vista.AYER) { vista = Vista.AYER }
                    VistaButton("Semana anterior", vista == Vista.SEMANA) { vista = Vista.SEMANA }
                }
            }
            when (vista) {
                Vista.AYER -> DayData()
                Vista.SEMANA -> WeekData()
            }
        }
    }

    @Composable
    private fun RowScope.VistaButton(label: String, selected: Boolean, onClick: () -> Unit) {
        val colors = MaterialTheme.colorScheme
        Surface(
            onClick = onClick,
            modifier = Modifier.weight(1f).height(40.dp),
            shape = Soft,
            color = if (selected) colors.surface else Color.Transparent,
            contentColor = if (selected) colors.onSurface else colors.onSurfaceVariant,
            shadowElevation = if (selected) 1.dp else 0.dp,
        ) {
            Box(contentAlignment = Alignment.Center) { Text(label, style = MaterialTheme.typography.labelLarge) }
        }
    }

    @Composable
    private fun ColumnScope.DayData() {
        val ctx = this@MainActivity
        var summary by remember { mutableStateOf<JSONObject?>(null) }
        LaunchedEffect(Unit) {
            summary = withContext(Dispatchers.IO) { DailySummary(ctx).build(LocalDate.now().minusDays(1)) }
        }
        Muted("Tu día de ayer. Solo estos números salen de tu teléfono.")
        SummaryData(summary, semanal = false)
    }

    @Composable
    private fun ColumnScope.WeekData() {
        val ctx = this@MainActivity
        var loaded by remember { mutableStateOf(false) }
        var summary by remember { mutableStateOf<JSONObject?>(null) }
        LaunchedEffect(Unit) {
            summary = withContext(Dispatchers.IO) { WeeklySummary.average(WeeklySummary.days(ctx)) }
            loaded = true
        }
        val (lunes, domingo) = WeeklySummary.previousWeek(LocalDate.now())
        val dia = DateTimeFormatter.ofPattern("EEEE d", Locale("es"))
        val mes = DateTimeFormatter.ofPattern("MMMM", Locale("es"))
        val rango = if (lunes.month == domingo.month) "${lunes.format(dia)} a ${domingo.format(dia)} de ${domingo.format(mes)}"
        else "${lunes.format(dia)} de ${lunes.format(mes)} a ${domingo.format(dia)} de ${domingo.format(mes)}"
        Muted("Tu semana anterior: $rango. Promedio por día; se actualiza cada lunes.")
        if (!loaded) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return
        }
        SummaryData(summary ?: JSONObject(), semanal = true)
    }

    @Composable
    private fun ColumnScope.SummaryData(s: JSONObject?, semanal: Boolean) {
        if (s == null) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return
        }
        val screenMin = s.optDouble("pantalla_min", 0.0)
        if (screenMin < 1) {
            Section {
                Text(
                    if (semanal) "Aún no hay datos de la semana anterior" else "Aún no hay datos de ayer",
                    style = MaterialTheme.typography.titleMedium,
                )
                Muted(
                    if (semanal) "Aparecen el lunes después de tu primera semana completa. Revisa que los permisos estén activos en la pestaña Hoy."
                    else "Revisa que los permisos estén activos en la pestaña Hoy y vuelve mañana."
                )
            }
            return
        }
        val first = if (s.isNull("hora_primer_uso")) "–" else clock(s.getDouble("hora_primer_uso"))
        val last = if (s.isNull("hora_ultimo_uso")) "–" else clock(s.getDouble("hora_ultimo_uso"))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(if (semanal) "Pantalla al día" else "Pantalla", minutes(screenMin, short = true))
            Tile(if (semanal) "Desbloqueos al día" else "Desbloqueos", "${s.optInt("desbloqueos")}")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(if (semanal) "Primer uso habitual" else "Primer uso", first)
            Tile(if (semanal) "Último uso habitual" else "Último uso", last)
        }
        val cats = Categories.ALL.map { it to s.optDouble("${it}_min", 0.0) }
            .filter { it.second >= 1 }
            .sortedByDescending { it.second }
            .take(5)
        if (cats.isNotEmpty()) {
            Section("En qué lo usaste") {
                Text(
                    if (semanal) "Promedio por día. Toca una para ver qué apps cuenta." else "Toca una para ver qué apps cuenta.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val top = cats.first().second
                var open by remember { mutableStateOf<String?>(null) }
                cats.forEachIndexed { i, (c, m) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { open = if (open == c) null else c }.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(CATEGORY_NAMES[c] ?: c, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(minutes(m), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        Icon(
                            if (open == c) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            if (open == c) "Cerrar" else "Ver qué apps cuenta",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp).size(18.dp),
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(10.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(5.dp))) {
                        Box(
                            Modifier.fillMaxWidth((m / top).toFloat()).height(10.dp).background(
                                if (i == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                                RoundedCornerShape(5.dp),
                            )
                        )
                    }
                    if (open == c) {
                        Text(
                            CATEGORY_DESC[c] ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                }
            }
        }
        Section {
            otherFacts(s).forEachIndexed { i, (label, value) ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                    Text(value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    private fun otherFacts(j: JSONObject): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        if (j.has("notificaciones")) out += "Notificaciones" to "${j.optInt("notificaciones")}"
        out += "Apps instaladas" to "${j.optInt("apps_instaladas")}"
        return out
    }

    private fun minutes(m: Double, short: Boolean = false): String {
        val t = m.roundToInt()
        return when {
            t < 60 -> "$t min"
            short -> "${t / 60} h ${"%02d".format(t % 60)}"
            else -> "${t / 60} h ${"%02d".format(t % 60)} min"
        }
    }

    /** Cuadro tipo widget: etiqueta arriba, número grande abajo. */
    @Composable
    private fun RowScope.Tile(label: String, value: String) {
        Card(
            Modifier.weight(1f).aspectRatio(1.25f),
            shape = CardShape,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Muted(label)
                Text(value, style = MaterialTheme.typography.headlineMedium, maxLines = 1)
            }
        }
    }

    /** Horas desde la medianoche (pueden pasar de 24) a reloj. */
    private fun clock(h: Double): String {
        val total = (h * 60).roundToInt()
        return "%d:%02d".format((total / 60) % 24, total % 60)
    }

    // ---------- Ajustes ----------

    @Composable
    private fun SettingsTab(
        padding: PaddingValues,
        store: Store,
        permisos: Permisos,
        paused: Boolean,
        onPause: (Boolean) -> Unit,
        onShowPermisos: () -> Unit,
        onLeave: () -> Unit,
    ) {
        var confirmLeave by remember { mutableStateOf(false) }
        Page(padding) {
            Section("Tu participación") {
                Muted("Tu código de participante")
                CodeBox(store)
                Row(Modifier.fillMaxWidth().clickable { onPause(!paused) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Pausar la recolección", style = MaterialTheme.typography.bodyLarge)
                        Muted("No se registra nada mientras esté en pausa.")
                    }
                    Switch(paused, onPause)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().clickable(onClick = onShowPermisos).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Permisos", style = MaterialTheme.typography.bodyLarge)
                        Muted(
                            when (permisos.missing) {
                                0 -> "Los ${permisos.total} están activos"
                                1 -> "Falta 1 por activar"
                                else -> "Faltan ${permisos.missing} por activar"
                            }
                        )
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Section("Salir del estudio") {
                Muted("La app deja de registrar. Lo que ya se envió se conserva y se publica con los datos del estudio.")
                OutlinedButton(
                    onClick = { confirmLeave = true },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = Soft,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                ) { Text("Salir del estudio") }
            }
            Text(
                "Versión ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (confirmLeave) {
            AlertDialog(
                onDismissRequest = { confirmLeave = false },
                title = { Text("¿Salir del estudio?") },
                text = {
                    Text(
                        "La app deja de registrar desde ahora. Los datos que ya enviaste se conservan y se publican con los datos del estudio.\n\n" +
                            "Después te guiamos para volver a activar la protección que desactivaste al instalarla."
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmLeave = false
                            store.left = true
                            Scheduler.leave(this)
                            onLeave()
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Sí, salir") }
                },
                dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Cancelar") } },
            )
        }
    }

    // ---------- Permisos ----------

    @Composable
    private fun PermisosTab(padding: PaddingValues, permisos: Permisos) {
        Page(padding) {
            Muted("Toca cada uno para ver para qué sirve.")
            Section {
                PermisoRow("Datos de uso", permisos.usage, "Mide cuánto tiempo usas el teléfono y en qué tipo de apps. Nunca lee tus mensajes, fotos ni contactos.", ::openUsageAccess)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PermisoRow("Funcionar de noche", permisos.battery, "Evita que Android cierre la app. No toma ningún dato.", ::openBattery)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PermisoRow("Recordatorio de la noche", permisos.reminders, "Te avisa cuando toca responder la pregunta del día. No toma ningún dato.", ::requestReminders)
                if (permisos.counter != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    PermisoRow("Contar notificaciones", permisos.counter, "Solo cuenta cuántas llegan. Nunca ve de qué app son ni qué dicen.", ::openNotificationAccess)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PermisoRow("Sin permiso especial", null, "Anota el nivel de batería, si está cargando y si usas wifi o datos. Nada más.", null)
            }
        }
    }

    /** Fila que se despliega al tocarla. [ok] null = informativa, sin estado. */
    @Composable
    private fun PermisoRow(title: String, ok: Boolean?, detail: String, onFix: (() -> Unit)?) {
        val colors = MaterialTheme.colorScheme
        var open by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(28.dp).background(
                        when (ok) { true -> colors.secondaryContainer; false -> colors.tertiaryContainer; null -> colors.surfaceVariant },
                        RoundedCornerShape(9.dp),
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    when (ok) {
                        true -> Icon(Icons.Default.Check, null, tint = colors.onSecondaryContainer, modifier = Modifier.size(16.dp))
                        false -> Text("!", color = colors.onTertiaryContainer, fontWeight = FontWeight.Bold)
                        null -> Text("i", color = colors.onSurface, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Muted(when (ok) { true -> "Activo"; false -> "Apagado"; null -> "Batería y tipo de red" })
                }
                if (ok == false && onFix != null) {
                    FilledTonalButton(
                        onClick = onFix,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer),
                    ) { Text("Activar") }
                } else {
                    Icon(
                        if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        if (open) "Cerrar" else "Ver para qué sirve",
                        tint = colors.onSurfaceVariant,
                    )
                }
            }
            if (open) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 40.dp, top = 8.dp),
                )
            }
        }
    }

    private fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), ctx.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), ctx.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private companion object {
        val CATEGORY_NAMES = mapOf(
            "social" to "Redes sociales",
            "mensajeria" to "Mensajería",
            "juegos" to "Juegos",
            "video" to "Video",
            "productividad" to "Productividad",
            "educacion" to "Educación",
            "finanzas" to "Finanzas",
            "compras" to "Compras",
            "otros" to "Otras apps",
        )
        val CATEGORY_DESC = mapOf(
            "social" to "Instagram, TikTok, Facebook, X, Snapchat, Reddit, Pinterest.",
            "mensajeria" to "WhatsApp, Telegram, Messenger, Mensajes, Discord.",
            "juegos" to "Las apps que tu teléfono marca como juegos.",
            "video" to "YouTube, Netflix, Disney+, Twitch.",
            "productividad" to "Gmail, Calendario, Docs, Outlook, Teams, Slack.",
            "educacion" to "Duolingo, Classroom.",
            "finanzas" to "Apps de bancos y billeteras.",
            "compras" to "Mercado Libre, Amazon.",
            "otros" to "Navegador, cámara, mapas, música y todo lo que no entra en otro grupo. Las apps de salud, citas, religión o política también van aquí, para cuidar tu privacidad.",
        )
    }
}
