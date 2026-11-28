package com.blkdot.linohud

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                LinoHudScreen()
            }
        }
    }
}

@Composable
private fun LinoHudScreen() {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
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
                        fontSize = 25.sp,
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

            Spacer(modifier = Modifier.height(12.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "BUENAS TARDES",
                    color = Muted,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )
                Text(
                    text = "¿En qué puedo ayudarle?",
                    color = PrimaryText,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            HudPanel(
                title = "ASISTENTE",
                subtitle = "Lino está preparado para recibir órdenes."
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                HudTile(
                    modifier = Modifier.weight(1f),
                    title = "APLICACIONES",
                    subtitle = "Accesos rápidos"
                )
                HudTile(
                    modifier = Modifier.weight(1f),
                    title = "SISTEMA",
                    subtitle = "Estado del dispositivo"
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            Text(
                text = "LINO HUD  •  PROTOTIPO 0.1.0",
                modifier = Modifier.align(Alignment.CenterHorizontally),
                color = Muted,
                fontSize = 10.sp,
                letterSpacing = 1.sp
            )
        }
    }
}

@Composable
private fun HudPanel(title: String, subtitle: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel, RoundedCornerShape(18.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = title,
            color = Accent,
            fontSize = 10.sp,
            letterSpacing = 2.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = subtitle,
            color = PrimaryText,
            fontSize = 15.sp
        )
    }
}

@Composable
private fun HudTile(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String
) {
    Column(
        modifier = modifier
            .background(Panel, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(Accent.copy(alpha = 0.75f))
        )
        Text(
            text = title,
            color = PrimaryText,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.sp
        )
        Text(
            text = subtitle,
            color = Muted,
            fontSize = 11.sp
        )
    }
}
