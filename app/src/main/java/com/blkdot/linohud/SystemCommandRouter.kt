package com.blkdot.linohud

import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.provider.Settings
import java.text.Normalizer
import java.util.Locale

/** Deterministic allow-listed Android actions. Unknown commands remain assistant questions. */
object SystemCommandRouter {
    fun execute(context: Context, rawCommand: String): String? {
        val command = normalize(rawCommand)
        val accessibility = SystemControlAccessibilityService.instance

        fun launch(intent: Intent, success: String): String = try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            success
        } catch (_: Exception) {
            "Android no ha permitido abrir esa pantalla."
        }

        when {
            command in setOf("abre ajustes", "abrir ajustes", "configuracion", "abre configuracion") ->
                return launch(Intent(Settings.ACTION_SETTINGS), "He abierto los ajustes del dispositivo.")
            command.contains("ajustes de wifi") || command == "abre wifi" || command == "configura wifi" ->
                return if (android.os.Build.VERSION.SDK_INT >= 29)
                    launch(Intent(Settings.Panel.ACTION_WIFI), "He abierto el panel de Wi-Fi.")
                else launch(Intent(Settings.ACTION_WIFI_SETTINGS), "He abierto los ajustes de Wi-Fi.")
            command.contains("ajustes de bluetooth") || command == "abre bluetooth" ->
                return launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), "He abierto los ajustes de Bluetooth.")
            command.contains("ajustes de aplicaciones") || command == "gestiona aplicaciones" ->
                return launch(Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS), "He abierto la gestión de aplicaciones.")
            command.contains("ajustes de accesibilidad") || command == "configura accesibilidad" ->
                return launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "He abierto los ajustes de accesibilidad. Active Lino manualmente si desea permitir la interacción con otras aplicaciones.")
            command in setOf("vuelve atras", "volver atras", "retrocede") ->
                return if (accessibility?.goBack() == true) "He retrocedido." else "Active el servicio de accesibilidad de Lino para controlar la navegación."
            command in setOf("ir al inicio", "vuelve al inicio", "pantalla de inicio", "inicio") ->
                return if (accessibility?.goHome() == true) "He vuelto a la pantalla de inicio." else "Active el servicio de accesibilidad de Lino para controlar la pantalla de inicio."
            command in setOf("abre notificaciones", "mostrar notificaciones", "panel de notificaciones") ->
                return if (accessibility?.showNotifications() == true) "He desplegado las notificaciones." else "Active el servicio de accesibilidad de Lino para desplegar las notificaciones."
            command in setOf("abre ajustes rapidos", "mostrar ajustes rapidos", "panel rapido") ->
                return if (accessibility?.showQuickSettings() == true) "He desplegado los ajustes rápidos." else "Active el servicio de accesibilidad de Lino para desplegar los ajustes rápidos."
            command.startsWith("abre ") || command.startsWith("abrir ") ||
                command.startsWith("inicia ") || command.startsWith("iniciar ") -> {
                val appName = extractAppName(command)
                if (appName.isBlank()) return "Indíqueme qué aplicación desea abrir."

                val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val launchables = context.packageManager.queryIntentActivities(launcherIntent, 0)
                val matches = launchables.filter { info ->
                    normalize(info.loadLabel(context.packageManager).toString()) == appName
                }.ifEmpty {
                    launchables.filter { info ->
                        val label = normalize(info.loadLabel(context.packageManager).toString())
                        label.startsWith(appName) || appName.startsWith(label)
                    }
                }

                val distinctMatches = matches.distinctBy { it.activityInfo.packageName }
                if (distinctMatches.isEmpty()) return "No he encontrado «$appName» entre las aplicaciones que se pueden abrir."
                if (distinctMatches.size > 1) {
                    val names = distinctMatches.take(3).joinToString(", ") {
                        it.loadLabel(context.packageManager).toString()
                    }
                    return "He encontrado varias aplicaciones similares: $names. Dígame cuál desea abrir."
                }

                val selected = distinctMatches.first()
                val intent = context.packageManager.getLaunchIntentForPackage(selected.activityInfo.packageName)
                    ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(
                        selected.activityInfo.packageName, selected.activityInfo.name
                    )
                return launch(intent, "Abriendo " + selected.loadLabel(context.packageManager) + ".")
            }
        }
        return null
    }

    private fun extractAppName(command: String): String {
        var name = command
            .replaceFirst(Regex("^(abre|abrir|inicia|iniciar)\\s+"), "")
            .replaceFirst(Regex("^(la\\s+)?(aplicacion|app)\\s+(de\\s+)?"), "")
            .replace(Regex("\\s+(por favor|please)$"), "")
            .trim()
        return name
    }

    private fun normalize(value: String): String = Normalizer.normalize(
        value.lowercase(Locale.ROOT).trim(), Normalizer.Form.NFD
    ).replace("\\p{Mn}+".toRegex(), "")
}
