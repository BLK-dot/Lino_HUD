package com.blkdot.linohud

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Process
import android.widget.ImageView
import android.os.Build
import android.provider.Settings
import java.util.Calendar
import java.util.Date
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.delay
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState

private data class HudPalette(val name:String,val background:Long,val panel:Long,val accent:Long,val muted:Long,val primaryText:Long,val favorite:Long,val cornerDp:Int,val tagline:String)
private val HudPalettes = listOf(
 HudPalette("OBSIDIAN",0xFF0B0B0D,0xFF171719,0xFFB8F36B,0xFF9A9AA2,0xFFF3F3EF,0xFFF5C96A,12,"QUIET MODE · READY"),
 HudPalette("AURORA",0xFF07131A,0xFF102B33,0xFF55E6D0,0xFF92B8BD,0xFFE8FFFF,0xFFF6D36B,22,"AURORA LINK · ACTIVE"),
 HudPalette("CYBERDECK",0xFF030806,0xFF09150F,0xFF54FF8A,0xFF77A58A,0xFFD8FFE5,0xFFD6FF65,5,"CORE ONLINE // 01"),
 HudPalette("SOLAR",0xFFF2EFE7,0xFFFFFFFF,0xFFB95F32,0xFF756E64,0xFF24231F,0xFFD99A36,16,"YOUR DAY, IN ORDER"),
 HudPalette("ORBIT",0xFF0A0618,0xFF17102A,0xFFC18CFF,0xFFA99BC4,0xFFF4EDFF,0xFFFF75C8,24,"ORBITAL SYSTEM · ONLINE")
)
private data class AppEntry(val label:String,val packageName:String,val usageMillis:Long=0L)
private enum class AppSection(val title:String){ FAVORITES("FAVORITOS"), MOST_USED("HISTORIAL"), ALL("APPS") }
private enum class HudPage { HOME, SEARCH, APPS, SYSTEM, HISTORY, SETTINGS }

class MainActivity : ComponentActivity() {
 private val installedApps=mutableStateOf<List<AppEntry>>(emptyList())
 private val favoritePackages=mutableStateOf<Set<String>>(emptySet())
 private val hasUsageAccess=mutableStateOf(false)
 private val greeting=mutableStateOf(currentGreeting())
 private val wakeListening=mutableStateOf(false)
 private val hudIndex=mutableStateOf(0)
 private val showBrand=mutableStateOf(true)
 private val favoritesByUsage=mutableStateOf(true)

 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState); refreshApps()
  val prefs=getSharedPreferences("lino_hud_preferences",MODE_PRIVATE)
  wakeListening.value=prefs.getBoolean("wake_word_enabled",false)
  hudIndex.value=prefs.getInt("hud_theme_index",0).coerceIn(0,HudPalettes.lastIndex)
  showBrand.value=prefs.getBoolean("show_brand_name",true)
  favoritesByUsage.value=prefs.getBoolean("favorites_sort_by_usage",true)
  greeting.value=currentGreeting()
  setContent { MaterialTheme {
   LinoHudScreen(apps=installedApps.value,favorites=favoritePackages.value,hasUsageAccess=hasUsageAccess.value,
    greeting=greeting.value,wakeListening=wakeListening.value,themeIndex=hudIndex.value,showBrand=showBrand.value,
    favoritesByUsage=favoritesByUsage.value,
    onOpenApp=::openApp,onToggleFavorite=::toggleFavorite,onRequestUsageAccess=::openUsageAccessSettings,
    onEmergencyExit=::openHomeSettings,onToggleWakeWord=::toggleWakeWord,
    onSelectTheme={ i-> val safe=i.coerceIn(0,HudPalettes.lastIndex); hudIndex.value=safe; prefs.edit().putInt("hud_theme_index",safe).apply() },
    onToggleBrand={ val next=!showBrand.value; showBrand.value=next; prefs.edit().putBoolean("show_brand_name",next).apply() },
    onToggleFavoriteSort={ val next=!favoritesByUsage.value; favoritesByUsage.value=next; prefs.edit().putBoolean("favorites_sort_by_usage",next).apply() },
    onOpenAssistant={ startActivity(Intent(this,AssistantActivity::class.java)) },
    onOpenSystem={ startActivity(Intent(Settings.ACTION_SETTINGS)) }
   )
  } }
 }
 override fun onResume(){ super.onResume(); greeting.value=currentGreeting(); refreshApps() }
 @Suppress("DEPRECATION")
 private fun refreshApps(){
  val prefs=getSharedPreferences("lino_hud_preferences",MODE_PRIVATE)
  favoritePackages.value=prefs.getStringSet("favorite_packages",emptySet())?.toSet()?:emptySet()
  val ops=getSystemService(APP_OPS_SERVICE) as AppOpsManager
  hasUsageAccess.value=ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,Process.myUid(),packageName)==AppOpsManager.MODE_ALLOWED
  val usage=if(hasUsageAccess.value){ val now=System.currentTimeMillis(); (getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager).queryAndAggregateUsageStats(now-30L*24*60*60*1000,now).mapValues{it.value.totalTimeInForeground} }else emptyMap()
  val intent=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
  installedApps.value=packageManager.queryIntentActivities(intent,PackageManager.MATCH_ALL).mapNotNull{ r->
   val pkg=r.activityInfo?.packageName?:return@mapNotNull null
   if(pkg==packageName)null else AppEntry(r.loadLabel(packageManager).toString(),pkg,usage[pkg]?:0L)
  }.distinctBy{it.packageName}.sortedBy{it.label.lowercase()}
 }
 private fun toggleFavorite(pkg:String){ val next=favoritePackages.value.toMutableSet().apply{if(!add(pkg))remove(pkg)}; favoritePackages.value=next; getSharedPreferences("lino_hud_preferences",MODE_PRIVATE).edit().putStringSet("favorite_packages",next).apply() }
 private fun openApp(pkg:String){ packageManager.getLaunchIntentForPackage(pkg)?.let{runCatching{startActivity(it)}} }
 private fun toggleWakeWord(){
  val prefs=getSharedPreferences("lino_hud_preferences",MODE_PRIVATE)
  if(wakeListening.value){startService(Intent(this,WakeWordService::class.java).setAction(WakeWordService.ACTION_STOP));wakeListening.value=false;prefs.edit().putBoolean("wake_word_enabled",false).apply();return}
  if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),7105);return}
  if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),7106)
  try{val i=Intent(this,WakeWordService::class.java).setAction(WakeWordService.ACTION_START);if(Build.VERSION.SDK_INT>=26)startForegroundService(i)else startService(i);wakeListening.value=true;prefs.edit().putBoolean("wake_word_enabled",true).apply()}catch(_:Exception){wakeListening.value=false}
 }
 override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<String>,grantResults:IntArray){super.onRequestPermissionsResult(requestCode,permissions,grantResults);if(requestCode==7105&&grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED)toggleWakeWord()}
 private fun openUsageAccessSettings(){try{startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))}catch(_:ActivityNotFoundException){startActivity(Intent(Settings.ACTION_SETTINGS))}}
 private fun openHomeSettings(){try{startActivity(Intent(Settings.ACTION_HOME_SETTINGS))}catch(_:ActivityNotFoundException){startActivity(Intent(Settings.ACTION_SETTINGS))}}
}

@Composable
private fun LinoHudScreen(
 apps:List<AppEntry>,favorites:Set<String>,hasUsageAccess:Boolean,greeting:String,wakeListening:Boolean,themeIndex:Int,showBrand:Boolean,favoritesByUsage:Boolean,
 onOpenApp:(String)->Unit,onToggleFavorite:(String)->Unit,onRequestUsageAccess:()->Unit,onEmergencyExit:()->Unit,
 onToggleWakeWord:()->Unit,onSelectTheme:(Int)->Unit,onToggleBrand:()->Unit,onToggleFavoriteSort:()->Unit,onOpenAssistant:()->Unit,onOpenSystem:()->Unit
){
 val p=HudPalettes[themeIndex.coerceIn(0,HudPalettes.lastIndex)]
 var page by remember{mutableStateOf(HudPage.HOME)}
 var search by remember{mutableStateOf("")}
 var favoriteSearch by remember{mutableStateOf("")}
 val homeScrollState= rememberScrollState()
 val showFavoriteIcons = homeScrollState.value > 0
 val favApps=apps.filter{it.packageName in favorites}.let { list ->
  if(favoritesByUsage) list.sortedWith(compareByDescending<AppEntry>{it.usageMillis}.thenBy{it.label.lowercase()})
  else list.sortedBy{it.label.lowercase()}
 }
 val used=apps.filter{it.usageMillis>0}.sortedByDescending{it.usageMillis}.take(10)
 val shown=when(page){HudPage.HISTORY->used;HudPage.SEARCH->apps.filter{it.label.contains(search,true)};HudPage.APPS->apps;else->emptyList()}
 Surface(Modifier.fillMaxSize(),color=Color(p.background)){
  Box(Modifier.fillMaxSize()) {
   HudBackdrop(p, themeIndex, Modifier.fillMaxSize())
   Column(Modifier.fillMaxSize().padding(horizontal=18.dp,vertical=12.dp),horizontalAlignment=Alignment.CenterHorizontally){
   if(page==HudPage.HOME){
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(homeScrollState),horizontalAlignment=Alignment.CenterHorizontally){
     Spacer(Modifier.height(12.dp))
     DigitalHudClock(p, themeIndex)
     Spacer(Modifier.height(8.dp))
     if(showBrand) Row(verticalAlignment=Alignment.CenterVertically){Text("Lino ",color=Color(p.primaryText),fontSize=30.sp,fontWeight=FontWeight.Bold);Text("HUD",color=Color(p.accent),fontSize=30.sp,fontWeight=FontWeight.Bold)}
     Text(p.tagline,color=Color(p.primaryText),fontSize=12.sp)
     Spacer(Modifier.height(20.dp))
     Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(p.cornerDp.dp)).background(Color(p.panel)).clickable{onOpenAssistant()}.padding(16.dp),verticalAlignment=Alignment.CenterVertically){
      Box(Modifier.width(4.dp).height(48.dp).background(Color(p.accent),CircleShape))
      Spacer(Modifier.width(12.dp))
      Text("$greeting.\n¿En qué puedo ayudarle?",color=Color(p.primaryText),fontSize=15.sp)
     }
     Spacer(Modifier.height(20.dp))
     Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){
      HudAction("▦","Apps",p,Modifier.weight(1f)){page=HudPage.APPS}
      HudAction("⚙","Sistema",p,Modifier.weight(1f),onClick=onOpenSystem)
      HudAction("☷","Ajustes",p,Modifier.weight(1f)){page=HudPage.SETTINGS}
      HudAction("◷","Historial",p,Modifier.weight(1f)){page=HudPage.HISTORY}
     }
     Spacer(Modifier.height(18.dp))
     Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
      Text("FAVORITAS",color=Color(p.accent),fontSize=12.sp,fontWeight=FontWeight.Bold,letterSpacing=1.5.sp)
      BasicTextField(value=favoriteSearch,onValueChange={favoriteSearch=it},modifier=Modifier.weight(1f).height(32.dp).clip(RoundedCornerShape(10.dp)).background(Color(p.panel)).padding(horizontal=9.dp),singleLine=true,textStyle=androidx.compose.ui.text.TextStyle(color=Color(p.primaryText),fontSize=11.sp),decorationBox={inner->
       Row(verticalAlignment=Alignment.CenterVertically){Text("⌕",color=Color(p.accent),fontSize=16.sp);Spacer(Modifier.width(5.dp));inner()}
      })
      Text(if(favoritesByUsage)"USO ↓" else "A–Z",Modifier.clip(RoundedCornerShape(8.dp)).background(Color(p.panel)).clickable{onToggleFavoriteSort()}.padding(horizontal=9.dp,vertical=8.dp),color=Color(p.primaryText),fontSize=9.sp)
     }
     Spacer(Modifier.height(5.dp))
     val visibleFavorites=if(favoriteSearch.isBlank())favApps else apps.filter{it.label.contains(favoriteSearch,true)}.sortedBy{it.label.lowercase()}
     if(visibleFavorites.isEmpty()){
      Text(if(favoriteSearch.isBlank())"Añada aplicaciones con ☆ desde Apps para tenerlas aquí." else "No se encontraron aplicaciones.",color=Color(p.muted),fontSize=11.sp,modifier=Modifier.fillMaxWidth().padding(vertical=10.dp))
     } else {
      Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
       visibleFavorites.forEach{app->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(p.cornerDp.dp)).background(Color(p.panel)).clickable{onOpenApp(app.packageName)}.padding(horizontal=12.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically){
         if(showFavoriteIcons){AppIcon(app.packageName,Modifier.size(32.dp));Spacer(Modifier.width(10.dp))}
         Text(app.label,color=Color(p.primaryText),fontSize=13.sp,modifier=Modifier.weight(1f))
         if(favoriteSearch.isBlank()&&favoritesByUsage&&hasUsageAccess)Text(formatUsage(app.usageMillis),color=Color(p.muted),fontSize=9.sp)
         Text(if(app.packageName in favorites)"★" else "☆",Modifier.clickable{onToggleFavorite(app.packageName)}.padding(start=10.dp),color=Color(p.favorite),fontSize=17.sp)
        }
       }
      }
     }
    }

   } else {
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
     Text(when(page){HudPage.SEARCH->"BUSCAR";HudPage.APPS->"APLICACIONES";HudPage.SYSTEM->"SISTEMA";HudPage.HISTORY->"HISTORIAL";HudPage.SETTINGS->"PERSONALIZACIÓN";else->"LINO"},color=Color(p.accent),fontSize=17.sp,fontWeight=FontWeight.Bold)
     Text("←",Modifier.clickable{page=HudPage.HOME}.padding(8.dp),color=Color(p.primaryText),fontSize=22.sp)
    }
    Spacer(Modifier.height(12.dp))
    when(page){
     HudPage.SETTINGS->{
      Text("ELIJA SU INTERFAZ",color=Color(p.muted),fontSize=11.sp)
      Spacer(Modifier.height(8.dp))
      HudPalettes.forEachIndexed{i,palette-> Row(Modifier.fillMaxWidth().padding(vertical=4.dp).clip(RoundedCornerShape(12.dp)).background(Color(palette.panel)).clickable{onSelectTheme(i)}.padding(14.dp),verticalAlignment=Alignment.CenterVertically){Box(Modifier.size(18.dp).clip(CircleShape).background(Color(palette.accent)));Spacer(Modifier.width(12.dp));Text(palette.name,color=Color(palette.primaryText),modifier=Modifier.weight(1f));Text(if(i==themeIndex)"✓"else"›",color=Color(palette.accent))} }
      Spacer(Modifier.height(8.dp))
      Button(onClick=onToggleBrand,Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Color(p.panel))){Text(if(showBrand)"MARCA VISIBLE: LINO HUD" else "MARCA OCULTA",color=Color(p.primaryText))}
      Button(onClick=onToggleWakeWord,Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Color(p.panel))){Text(if(wakeListening)"DESACTIVAR «LINO»" else "ACTIVAR «LINO»",color=Color(p.primaryText))}
      Button(onClick=onEmergencyExit,Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Color(p.panel))){Text("SALIR DE LINO / INICIO",color=Color(p.primaryText))}
     }
     HudPage.SYSTEM->{Button(onClick=onOpenSystem,Modifier.fillMaxWidth()){Text("ABRIR AJUSTES DE ANDROID")};Button(onClick=onToggleWakeWord,Modifier.fillMaxWidth()){Text(if(wakeListening)"DETENER ESCUCHA" else "ACTIVAR ESCUCHA «LINO»")}}
     else->{
      if(page==HudPage.SEARCH){
       BasicTextField(value=search,onValueChange={search=it},modifier=Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(p.panel)).padding(14.dp),singleLine=true,textStyle=androidx.compose.ui.text.TextStyle(color=Color(p.primaryText),fontSize=16.sp),decorationBox={inner->if(search.isEmpty())Text("Buscar aplicaciones…",color=Color(p.muted));inner()})
      }
      if((page==HudPage.HISTORY)&&!hasUsageAccess)Button(onClick=onRequestUsageAccess){Text("ACTIVAR ESTADÍSTICAS DE USO")}
      LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)){
       items(shown,key={it.packageName}){app->Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(p.panel)).clickable{onOpenApp(app.packageName)}.padding(13.dp),verticalAlignment=Alignment.CenterVertically){if(page==HudPage.APPS){AppIcon(app.packageName,Modifier.size(32.dp));Spacer(Modifier.width(10.dp))};Text(app.label,color=Color(p.primaryText),modifier=Modifier.weight(1f));if(page==HudPage.HISTORY)Text(formatUsage(app.usageMillis),color=Color(p.muted),fontSize=10.sp);Text(if(app.packageName in favorites)"★" else "☆",Modifier.clickable{onToggleFavorite(app.packageName)}.padding(6.dp),color=Color(p.favorite),fontSize=20.sp)}}
      }
     }
    }
   }
   val micTransition = rememberInfiniteTransition()
   val micScale by micTransition.animateFloat(initialValue=1f,targetValue=if(wakeListening)1.08f else 1f,animationSpec=infiniteRepeatable(animation=tween(durationMillis=850),repeatMode=RepeatMode.Reverse))
   val micAlpha by micTransition.animateFloat(initialValue=1f,targetValue=if(wakeListening).78f else 1f,animationSpec=infiniteRepeatable(animation=tween(durationMillis=850),repeatMode=RepeatMode.Reverse))
   Box(Modifier.fillMaxWidth().padding(bottom=6.dp)){
    Box(Modifier.align(Alignment.Center).size(92.dp).graphicsLayer{scaleX=micScale;scaleY=micScale;alpha=micAlpha}.clip(CircleShape).background(Color(p.panel)).clickable{onOpenAssistant()},contentAlignment=Alignment.Center){
     Box(Modifier.size(82.dp).clip(CircleShape).background(Color(p.accent).copy(alpha=.13f)),contentAlignment=Alignment.Center){Text("🎙",color=Color(p.accent),fontSize=36.sp)}
    }
    Text("☰",Modifier.align(Alignment.CenterEnd).clickable{page=HudPage.SETTINGS}.padding(8.dp),color=Color(p.primaryText),fontSize=22.sp)
   }
   }
  }
 }
}

@Composable
private fun DigitalHudClock(p: HudPalette, themeIndex: Int) {
 var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
 LaunchedEffect(Unit) {
  while (true) {
   now = System.currentTimeMillis()
   delay(1000)
  }
 }
 val time = remember(now) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)) }
 val date = remember(now) { SimpleDateFormat("EEEE · dd MMM", Locale("es", "ES")).format(Date(now)).uppercase(Locale("es", "ES")) }
 val seconds = remember(now) { SimpleDateFormat("ss", Locale.getDefault()).format(Date(now)) }
 val shape = RoundedCornerShape(if (themeIndex == 2) 4.dp else 12.dp)
 val label = when (themeIndex) {
  0 -> "SYSTEM TIME  /  LOCAL"
  1 -> "AURORA CHRONO LINK"
  2 -> "SYS.CLOCK // " + seconds
  3 -> "HORA LOCAL"
  else -> "ORBITAL TIME SYNC"
 }
 Box(
  Modifier.width(250.dp).height(76.dp).clip(shape)
   .background(Color(p.panel).copy(alpha = if (themeIndex == 1) .88f else 1f))
   .border(if (themeIndex == 2) 1.5.dp else 1.dp, Color(p.accent).copy(alpha = .75f), shape)
   .padding(horizontal = 16.dp, vertical = 7.dp),
  contentAlignment = Alignment.Center
 ) {
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
   Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
    Text(label, color = Color(p.accent), fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1)
    Text(time, color = Color(p.primaryText), fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = if (themeIndex == 2) 2.sp else 1.sp)
   }
   Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(date, color = Color(p.muted), fontSize = 8.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    Text(when(themeIndex) { 0 -> "● READY"; 1 -> "◇ SYNC"; 2 -> "ONLINE"; 3 -> "TODAY"; else -> "✦ ORBIT" },
     color = Color(p.accent), fontSize = 9.sp, fontWeight = FontWeight.Bold)
   }
  }
 }
}

@Composable
private fun HudBackdrop(p:HudPalette,themeIndex:Int,modifier:Modifier=Modifier){
 Canvas(modifier){
  val accent=Color(p.accent)
  val w=size.width; val h=size.height
  when(themeIndex){
   0->{ for(i in 0..5){ val y=h*(.12f+i*.15f); drawLine(accent.copy(alpha=.12f),androidx.compose.ui.geometry.Offset(0f,y),androidx.compose.ui.geometry.Offset(w*.22f,y-h*.09f),2.dp.toPx()); drawLine(accent.copy(alpha=.16f),androidx.compose.ui.geometry.Offset(w,y+h*.03f),androidx.compose.ui.geometry.Offset(w*.78f,y-h*.08f),2.dp.toPx()) } }
   1->{ for(i in 0..7){drawCircle(accent.copy(alpha=.05f),radius=(w*.12f+i*w*.09f),center=androidx.compose.ui.geometry.Offset(w*.5f,h*.48f),style=Stroke(width=2.dp.toPx()))} }
   2->{ for(i in 0..11){val y=h*i/12f;drawLine(accent.copy(alpha=.13f),androidx.compose.ui.geometry.Offset(0f,y),androidx.compose.ui.geometry.Offset(w,y),1.dp.toPx())};for(i in 0..7){val x=w*i/7f;drawLine(accent.copy(alpha=.08f),androidx.compose.ui.geometry.Offset(x,0f),androidx.compose.ui.geometry.Offset(x,h),1.dp.toPx())};drawCircle(accent.copy(alpha=.16f),radius=w*.37f,center=androidx.compose.ui.geometry.Offset(w*.5f,h*.25f),style=Stroke(width=2.dp.toPx()))}
   3->{val path=Path().apply{moveTo(w*.55f,0f);lineTo(w*.9f,0f);lineTo(w*.35f,h*.45f);lineTo(0f,h*.45f);close()};drawPath(path,accent.copy(alpha=.08f));val lower=Path().apply{moveTo(w*.75f,h);lineTo(w,h*.78f);lineTo(w,h);close()};drawPath(lower,accent.copy(alpha=.1f))}
   else->{for(i in 0..5){drawCircle(accent.copy(alpha=.16f/(i+1)),radius=w*(.12f+i*.13f),center=androidx.compose.ui.geometry.Offset(w*.5f,h*.42f),style=Stroke(width=(2+i).dp.toPx()))};drawCircle(Color(0xFF4D70FF).copy(alpha=.12f),radius=w*.32f,center=androidx.compose.ui.geometry.Offset(w*.12f,h*.78f))}
  }
 }
}

@Composable
private fun LinoMark(p:HudPalette,iconSize: androidx.compose.ui.unit.Dp=112.dp){
 Canvas(Modifier.size(iconSize)){
  val c=Color(p.accent); val centerX=size.width/2;val centerY=size.height/2
  drawCircle(c.copy(alpha=.12f),radius=size.minDimension*.48f)
  drawCircle(c,radius=size.minDimension*.43f,style=Stroke(width=3.dp.toPx()))
  val face=Path().apply{moveTo(centerX,centerY-size.height*.28f);lineTo(centerX+size.width*.25f,centerY-size.height*.13f);lineTo(centerX+size.width*.25f,centerY+size.height*.16f);lineTo(centerX,centerY+size.height*.29f);lineTo(centerX-size.width*.25f,centerY+size.height*.16f);lineTo(centerX-size.width*.25f,centerY-size.height*.13f);close()}
  drawPath(face,Color(p.background),style=Stroke(width=3.dp.toPx()))
  drawCircle(c,radius=size.minDimension*.055f,center=androidx.compose.ui.geometry.Offset(centerX-size.width*.105f,centerY))
  drawCircle(c,radius=size.minDimension*.055f,center=androidx.compose.ui.geometry.Offset(centerX+size.width*.105f,centerY))
 }
}
@Composable
private fun HudAction(icon:String,label:String,p:HudPalette,modifier:Modifier=Modifier,onClick:()->Unit){
  Column(modifier.clip(RoundedCornerShape(p.cornerDp.dp)).background(Color(p.panel)).clickable(onClick=onClick).padding(vertical=11.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(4.dp)){
   Text(icon,color=Color(p.accent),fontSize=22.sp);Text(label,color=Color(p.primaryText),fontSize=9.sp,maxLines=1)
  }
 }

@Composable
private fun AppIcon(packageName:String,modifier:Modifier=Modifier){
 AndroidView(factory={context->ImageView(context).apply{scaleType=ImageView.ScaleType.FIT_CENTER}},modifier=modifier,update={view->runCatching{view.setImageDrawable(view.context.packageManager.getApplicationIcon(packageName))}})
}
@Composable
private fun AppRow(app:AppEntry,isFavorite:Boolean,showUsage:Boolean,onClick:()->Unit,onToggleFavorite:()->Unit,palette:HudPalette){
 Row(Modifier.fillMaxWidth().background(Color(palette.panel),RoundedCornerShape(palette.cornerDp.dp)).clickable(onClick=onClick).padding(12.dp),verticalAlignment=Alignment.CenterVertically){
  Text(app.label.take(1).uppercase(),color=Color(palette.accent),fontSize=18.sp,fontWeight=FontWeight.Bold);Spacer(Modifier.width(12.dp));Text(app.label,color=Color(palette.primaryText),modifier=Modifier.weight(1f));if(showUsage)Text(formatUsage(app.usageMillis),color=Color(palette.muted),fontSize=10.sp);Text(if(isFavorite)"★" else "☆",Modifier.clickable(onClick=onToggleFavorite).padding(8.dp),color=Color(palette.favorite),fontSize=20.sp)
 }
}
private fun formatUsage(millis:Long):String{val m=millis/60000L;val h=m/60L;val r=m%60L;return if(h>0)"$h h $r min" else "$r min"}
private fun currentGreeting():String=when(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)){in 6..11->"Buenos días";in 12..19->"Buenas tardes";else->"Buenas noches"}
