package com.blkdot.linohud

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Background = Color(0xFF080D16)
private val Panel = Color(0xFF111B2A)
private val Accent = Color(0xFF42C8F5)
private val Muted = Color(0xFF91A4B8)
private val PrimaryText = Color(0xFFEAF4FC)

private data class AppEntry(
    val label: String,
    val packageName: String
)

class MainActivity : ComponentActivity() {

    private val installedApps = androidx.compose.runtime.mutableStateOf<List<AppEntry>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshApps()
        setContent {
            MaterialTheme {
                LinoHudScreen(
                    apps = installedApps.value,
                    onOpenApp = ::openApp,
                    onEmergencyExit = ::openHomeSettings
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshApps()
    }

    @Suppress("DEPRECATION")
    private fun refreshApps() {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        installedApps.value = packageManager
            .queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            .mapNotNull { resolveInfo ->
                val packageName = resolveInfo.activityInfo?.packageName ?: return@mapNotNull null
                if (packageName == this.packageName) return@mapNotNull null
                AppEntry(
                    label = resolveInfo.loadLabel(packageManager).toString(),
                    packageName = packageName
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    private fun openApp(packageName: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName) ?: return
        runCatching { startActivity(launchIntent) }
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
    onOpenApp: (String) -> Unit,
    onEmergencyExit: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Background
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
                        text = "LINO",
                        color = PrimaryText,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 5.sp
                    )
                    Text(
                        text = "PERSONAL HUD",
                        color = Accent,
                        fontSize = 10.sp,
                        letterSpacing = 2.sp
                    )
                }
                Text(
                    text = "SYSTEM ONLINE",
                    color = Accent,
                    fontSize = 10.sp,
                    letterSpacing = 1.sp
                )
            }

            Button(
                onClick = onEmergencyExit,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF26394B),
                    contentColor = PrimaryText
                ),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(
                    text = "SALIR DE LINO  ·  AJUSTES DE INICIO",
                    modifier = Modifier.padding(vertical = 5.dp),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = "ASISTENTE PERSONAL",
                    color = Muted,
                    fontSize = 10.sp,
                    letterSpacing = 2.sp
                )
                Text(
                    text = "Buenos días. ¿En qué puedo ayudarle?",
                    color = PrimaryText,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Seleccione una aplicación para abrirla.",
                    color = Muted,
                    fontSize = 13.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "APLICACIONES",
                    color = Accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp
                )
                Text(
                    text = apps.size.toString() + " disponibles",
                    color = Muted,
                    fontSize = 11.sp
                )
            }

            if (apps.isEmpty()) {
                Text(
                    text = "No se han encontrado aplicaciones disponibles.",
                    color = Muted,
                    fontSize = 13.sp
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(apps, key = { it.packageName }) { app ->
                        AppRow(app = app, onClick = { onOpenApp(app.packageName) })
                    }
                }
            }

            Text(
                text = "LINO HUD  ·  LAUNCHER INICIAL",
                modifier = Modifier.align(Alignment.CenterHorizontally),
                color = Muted,
                fontSize = 10.sp,
                letterSpacing = 1.sp
            )
        }
    }
}

@Composable
private fun AppRow(
    app: AppEntry,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel, RoundedCornerShape(13.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier.size(38.dp),
            color = Color(0xFF1B3448),
            shape = RoundedCornerShape(11.dp)
        ) {
            androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                Text(
                    text = app.label.take(1).uppercase(),
                    color = Accent,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(modifier = Modifier.width(13.dp))
        Text(
            text = app.label,
            color = PrimaryText,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(text = "ABRIR  ›", color = Accent, fontSize = 10.sp)
    }
}
