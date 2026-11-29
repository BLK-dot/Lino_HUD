package com.blkdot.linohud

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Process
import android.os.Build
import android.provider.Settings
import java.util.Calendar
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class HudPalette(val name: String, val background: Long, val panel: Long, val accent: Long, val muted: Long, val primaryText: Long, val favorite: Long, val cornerDp: Int, val tagline: String)
private val HudPalettes = listOf(
    HudPalette("OBSIDIAN", 0xFF0B0B0D, 0xFF171719, 0xFFB8F36B, 0xFF9A9AA2, 0xFFF3F3EF, 0xFFF5C96A, 8, "QUIET MODE · READY"),
    HudPalette("AURORA", 0xFF07131A, 0xFF102B33, 0xFF55E6D0, 0xFF92B8BD, 0xFFE8FFFF, 0xFFF6D36B, 22, "AURORA LINK · ACTIVE"),
    HudPalette("CYBERDECK", 0xFF030806, 0xFF09150F, 0xFF54FF8A, 0xFF77A58A, 0xFFD8FFE5, 0xFFD6FF65, 4, "CORE ONLINE // 01"),
    HudPalette("SOLAR", 0xFFF2EFE7, 0xFFFFFFFF, 0xFFB95F32, 0xFF756E64, 0xFF24231F, 0xFFD99A36, 12, "YOUR DAY, IN ORDER"),
    HudPalette("ORBIT", 0xFF0A0618, 0xFF17102A, 0xFFC18CFF, 0xFFA99BC4, 0xFFF4EDFF, 0xFFFF75C8, 24, "ORBITAL SYSTEM · ONLINE")
)

private data class AppEntry(
    val label: String,
    val packageName: String,
    val usageMillis: Long = 0L
)

private enum class AppSection(val title: String) {
    FAVORITES("FAVORITAS"),
    MOST_USED("MÁS USADAS"),
    ALL("TODAS")
}

class MainActivity : ComponentActivity() {

    private val installedApps = mutableStateOf<List<AppEntry>>(emptyList())
    private val favoritePackages = mutableStateOf<Set<String>>(emptySet())
    private val hasUsageAccess = mutableStateOf(false)
    private val greeting = mutableStateOf(currentGreeting())
    private val wakeListening = mutableStateOf(false)
    private val hudIndex = mutableStateOf(0)
    private val showBrand = mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshApps()
        val preferences = getSharedPreferences("lino_hud_preferences", MODE_PRIVATE)
        wakeListening.value = preferences.getBoolean("wake_word_enabled", false)
        hudIndex.value = preferences.getInt("hud_theme_index", 0).coerceIn(0, HudPalettes.lastIndex)
        showBrand.value = preferences.getBoolean("show_brand_name", true)
        greeting.value = currentGreeting()
        setContent {
            MaterialTheme {
                LinoHudScreen(
                    apps = installedApps.value,
                    favorites = favoritePackages.value,
                    hasUsageAccess = hasUsageAccess.value,
                    greeting = greeting.value,
                    wakeListening = wakeListening.value,
                    themeIndex = hudIndex.value,
                    showBrand = showBrand.value,
                    onOpenApp = ::openApp,
                    onToggleFavorite = ::toggleFavorite,
                    onRequestUsageAccess = ::openUsageAccessSettings,
                    onEmergencyExit = ::openHomeSettings,
                    onToggleWakeWord = ::toggleWakeWord,
                    onSelectTheme = { index ->
                        val safe = index.coerceIn(0, HudPalettes.lastIndex)
                        hudIndex.value = safe
                        getSharedPreferences("lino_hud_preferences", MODE_PRIVATE).edit().putInt("hud_theme_index", safe).apply()
                    },
                    onToggleBrand = {
                        val updated = !showBrand.value
                        showBrand.value = updated
                        getSharedPreferences("lino_hud_preferences", MODE_PRIVATE).edit().putBoolean("show_brand_name", updated).apply()
                    },
                    onOpenAssistant = { startActivity(Intent(this, AssistantActivity::class.java)) }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        greeting.value = currentGreeting()
        refreshApps()
    }

    @Suppress("DEPRECATION")
    private fun refreshApps() {
        val prefs = getSharedPreferences("lino_hud_preferences", MODE_PRIVATE)
        favoritePackages.value = prefs.getStringSet("favorite_packages", emptySet())
            ?.toSet() ?: emptySet()

        val appOps = getSystemService(APP_OPS_SERVICE) as AppOpsManager
        hasUsageAccess.value = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            packageName
        ) == AppOpsManager.MODE_ALLOWED

        val usageByPackage = if (hasUsageAccess.value) {
            val now = System.currentTimeMillis()
            val usageManager = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
            usageManager.queryAndAggregateUsageStats(
                now - 30L * 24L * 60L * 60L * 1000L,
                now
            ).mapValues { it.value.totalTimeInForeground }
        } else {
            emptyMap()
        }

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        installedApps.value = packageManager
            .queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            .mapNotNull { resolveInfo ->
                val packageName = resolveInfo.activityInfo?.packageName ?: return@mapNotNull null
                if (packageName == this.packageName) return@mapNotNull null
                AppEntry(
                    label = resolveInfo.loadLabel(packageManager).toString(),
                    packageName = packageName,
                    usageMillis = usageByPackage[packageName] ?: 0L
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    private fun toggleFavorite(packageName: String) {
        val updated = favoritePackages.value.toMutableSet().apply {
            if (!add(packageName)) remove(packageName)
        }
        favoritePackages.value = updated
        getSharedPreferences("lino_hud_preferences", MODE_PRIVATE)
            .edit()
            .putStringSet("favorite_packages", updated)
            .apply()
    }

    private fun openApp(packageName: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName) ?: return
        runCatching { startActivity(launchIntent) }
    }

    private fun toggleWakeWord() {
        val prefs = getSharedPreferences("lino_hud_preferences", MODE_PRIVATE)
        if (wakeListening.value) {
            startService(Intent(this, WakeWordService::class.java).setAction(WakeWordService.ACTION_STOP))
            wakeListening.value = false
            prefs.edit().putBoolean("wake_word_enabled", false).apply()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7105)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7106)
        }
        try {
            val serviceIntent = Intent(this, WakeWordService::class.java).setAction(WakeWordService.ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent) else startService(serviceIntent)
            wakeListening.value = true
            prefs.edit().putBoolean("wake_word_enabled", true).apply()
        } catch (_: Exception) {
            wakeListening.value = false
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7105 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) toggleWakeWord()
    }

    private fun openUsageAccessSettings() {
        try {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun openHomeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }
}

@Composable
private fun LinoHudScreen(
    apps: List<AppEntry>,
    favorites: Set<String>,
    hasUsageAccess: Boolean,
    greeting: String,
    wakeListening: Boolean,
    themeIndex: Int,
    showBrand: Boolean,
    onOpenApp: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onRequestUsageAccess: () -> Unit,
    onEmergencyExit: () -> Unit,
    onToggleWakeWord: () -> Unit,
    onSelectTheme: (Int) -> Unit,
    onToggleBrand: () -> Unit,
    onOpenAssistant: () -> Unit
) {
    val palette = HudPalettes[themeIndex.coerceIn(0, HudPalettes.lastIndex)]
    val selectedSection = remember { mutableStateOf(AppSection.FAVORITES) }
    val favoriteApps = apps.filter { it.packageName in favorites }
        .sortedBy { it.label.lowercase() }
    val mostUsedApps = apps.filter { it.usageMillis > 0L }
        .sortedByDescending { it.usageMillis }
        .take(10)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(palette.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = if (showBrand) "LINO" else "",
                        color = Color(palette.primaryText),
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 5.sp
                    )
                    Text(
                        text = "",
                        color = Color(palette.accent),
                        fontSize = 10.sp,
                        letterSpacing = 2.sp
                    )
                }
                Text(
                    text = palette.tagline,
                    color = Color(palette.accent),
                    fontSize = 10.sp,
                    letterSpacing = 1.sp
                )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                HudPalettes.forEachIndexed { index, _ ->
                    val selected = index == themeIndex
                    Box(modifier = Modifier.weight(1f)
                        .background(if (selected) Color(palette.accent).copy(alpha = 0.2f) else Color(palette.panel), RoundedCornerShape(palette.cornerDp.dp))
                        .clickable { onSelectTheme(index) }.padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center) {
                        Text("0" + (index + 1), color = if (selected) Color(palette.accent) else Color(palette.muted), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Text("ESTILO: " + palette.name, color = Color(palette.muted), fontSize = 9.sp, letterSpacing = 1.sp)
            Button(onClick = onToggleBrand, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(palette.panel)), shape = RoundedCornerShape(palette.cornerDp.dp)) {
                Text(if (showBrand) "NOMBRE VISIBLE: LINO" else "NOMBRE OCULTO", color = Color(palette.primaryText), fontSize = 10.sp)
            }

            Button(
                onClick = onEmergencyExit,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(palette.panel),
                    contentColor = Color(palette.primaryText)
                ),
                shape = RoundedCornerShape(palette.cornerDp.dp)
            ) {
                Text(
                    text = "SALIR DE LINO  ·  AJUSTES DE INICIO",
                    modifier = Modifier.padding(vertical = 5.dp),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Button(
                onClick = onToggleWakeWord,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (wakeListening) Color(palette.accent).copy(alpha = 0.22f) else Color(palette.panel),
                    contentColor = Color(palette.primaryText)
                )
            ) {
                Text(if (wakeListening) "DESACTIVAR ACTIVACIÓN «LINO»" else "ACTIVAR PALABRA DE DESPERTAR «LINO»")
            }

            Column(
                modifier = Modifier.clickable(onClick = onOpenAssistant),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = "",
                    color = Color(palette.muted),
                    fontSize = 10.sp,
                    letterSpacing = 2.sp
                )
                Text(
                    text = "$greeting. ¿En qué puedo ayudarle?",
                    color = Color(palette.primaryText),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "",
                    color = Color(palette.muted),
                    fontSize = 13.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                AppSection.values().forEach { section ->
                    val selected = selectedSection.value == section
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                if (selected) Color(palette.accent).copy(alpha = 0.18f) else Color(palette.panel),
                                RoundedCornerShape(palette.cornerDp.dp)
                            )
                            .clickable { selectedSection.value = section }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = section.title,
                            color = if (selected) Color(palette.accent) else Color(palette.muted),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.4.sp
                        )
                    }
                }
            }

            val visibleApps = when (selectedSection.value) {
                AppSection.FAVORITES -> favoriteApps
                AppSection.MOST_USED -> mostUsedApps
                AppSection.ALL -> apps
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when (selectedSection.value) {
                        AppSection.FAVORITES -> "ACCESO RÁPIDO"
                        AppSection.MOST_USED -> "USO EN LOS ÚLTIMOS 30 DÍAS"
                        AppSection.ALL -> "LISTADO ALFABÉTICO"
                    },
                    color = Color(palette.accent),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp
                )
                Text(
                    text = when (selectedSection.value) {
                        AppSection.FAVORITES -> "${favoriteApps.size} guardadas"
                        AppSection.MOST_USED -> if (hasUsageAccess) "${mostUsedApps.size} aplicaciones" else "Sin permiso"
                        AppSection.ALL -> "${apps.size} disponibles"
                    },
                    color = Color(palette.muted),
                    fontSize = 10.sp
                )
            }

            if (selectedSection.value == AppSection.MOST_USED && !hasUsageAccess) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(palette.panel), RoundedCornerShape(palette.cornerDp.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Active el acceso a las estadísticas de uso",
                        color = Color(palette.primaryText),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Android necesita este permiso especial para que Lino pueda ordenar las aplicaciones por tiempo de uso. Los datos se consultan en el propio dispositivo.",
                        color = Color(palette.muted),
                        fontSize = 12.sp
                    )
                    Button(
                        onClick = onRequestUsageAccess,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(palette.accent)),
                        shape = RoundedCornerShape(palette.cornerDp.dp)
                    ) {
                        Text("ACTIVAR ESTADÍSTICAS", color = Color(palette.background), fontSize = 11.sp)
                    }
                }
            } else if (visibleApps.isEmpty()) {
                Text(
                    text = when (selectedSection.value) {
                        AppSection.FAVORITES -> "Todavía no tiene favoritas. Pulse la estrella de cualquier aplicación para añadirla aquí."
                        AppSection.MOST_USED -> "Aún no hay datos de uso disponibles. Vuelva a consultar esta sección después de utilizar sus aplicaciones."
                        AppSection.ALL -> "No se han encontrado aplicaciones disponibles."
                    },
                    color = Color(palette.muted),
                    fontSize = 13.sp
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(visibleApps, key = { it.packageName }) { app ->
                        AppRow(
                            app = app,
                            isFavorite = app.packageName in favorites,
                            showUsage = selectedSection.value == AppSection.MOST_USED,
                            onClick = { onOpenApp(app.packageName) },
                            onToggleFavorite = { onToggleFavorite(app.packageName) },
                            palette = palette
                        )
                    }
                }
            }

            Text(
                text = "",
                modifier = Modifier.align(Alignment.CenterHorizontally),
                color = Color(palette.muted),
                fontSize = 10.sp,
                letterSpacing = 1.sp
            )
        }
    }
}

@Composable
private fun AppRow(
    app: AppEntry,
    isFavorite: Boolean,
    showUsage: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    palette: HudPalette
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel, RoundedCornerShape(palette.cornerDp.dp))
            .clickable(onClick = onClick)
            .padding(start = 15.dp, end = 10.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier.size(38.dp),
            color = Color(palette.accent).copy(alpha = 0.14f),
            shape = RoundedCornerShape(palette.cornerDp.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = app.label.take(1).uppercase(),
                    color = Color(palette.accent),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(modifier = Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = app.label,
                color = Color(palette.primaryText),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            if (showUsage) {
                Text(
                    text = formatUsage(app.usageMillis),
                    color = Color(palette.muted),
                    fontSize = 10.sp
                )
            }
        }
        Text(
            text = if (isFavorite) "★" else "☆",
            modifier = Modifier
                .clickable(onClick = onToggleFavorite)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            color = if (isFavorite) Color(palette.favorite) else Color(palette.muted),
            fontSize = 22.sp
        )
    }
}

private fun formatUsage(millis: Long): String {
    val totalMinutes = millis / 60_000L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return if (hours > 0L) "${hours} h ${minutes} min de uso" else "${minutes} min de uso"
}


private fun currentGreeting(): String {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    return when (hour) {
        in 6..11 -> "Buenos días"
        in 12..19 -> "Buenas tardes"
        else -> "Buenas noches"
    }
}
