package de.adis.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun EffortControl(level:String,model:String,speed:String,enabled:Boolean,onLevel:(String)->Unit,onSpeed:(String)->Unit){
    var expanded by remember{mutableStateOf(false)}
    val levels=listOf("light","medium","high","ultra");val labels=listOf("Leicht","Mittel","Hoch","Ultra");val index=levels.indexOf(level).coerceAtLeast(0)
    Row(verticalAlignment=Alignment.CenterVertically){
        IconToggleButton(checked=speed!="normal",onCheckedChange={onSpeed(if(it)"fastdai" else "normal")},enabled=enabled,modifier=Modifier.size(36.dp)){BoltIcon(if(speed!="normal")Color(0xFF62A8FF)else MaterialTheme.colorScheme.onSurfaceVariant)}
        Box{
            TextButton(onClick={expanded=true},enabled=enabled){Text(labels[index]+" ⌄",fontSize=12.sp)}
            DropdownMenu(expanded=expanded,onDismissRequest={expanded=false},shape=RoundedCornerShape(20.dp),containerColor=Color(0xFF292A2D),modifier=Modifier.width(290.dp)){
                Column(Modifier.padding(horizontal=16.dp,vertical=8.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically){BoltIcon(Color(0xFFADB0B7));Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally){Text(labels[index],color=Color(0xFF62A8FF),fontWeight=FontWeight.SemiBold);Text(model,fontSize=11.sp,color=Color(0xFFB6B8BD),maxLines=1)};IconButton(onClick={onLevel("medium")},modifier=Modifier.size(30.dp)){Icon(Icons.Outlined.Refresh,"Auf Mittel zurücksetzen",tint=Color(0xFFADB0B7))}}
                    Slider(value=index.toFloat(),onValueChange={onLevel(levels[it.roundToInt().coerceIn(0,3)])},valueRange=0f..3f,steps=2,thumb={Box(Modifier.size(28.dp).background(Color.White,RoundedCornerShape(50)))},colors=SliderDefaults.colors(thumbColor=Color.White,activeTrackColor=Color(0xFF3986FA),inactiveTrackColor=Color(0xFF4B4D52)))
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text("Leicht",fontSize=10.sp,color=Color.LightGray);Text("Ultra",fontSize=10.sp,color=Color.LightGray)}
                }
            }
        }
    }
}

@Composable private fun BoltIcon(color:Color){ androidx.compose.foundation.Canvas(Modifier.size(22.dp)){ val p=androidx.compose.ui.graphics.Path().apply{moveTo(size.width*.58f,0f);lineTo(size.width*.15f,size.height*.55f);lineTo(size.width*.47f,size.height*.55f);lineTo(size.width*.38f,size.height);lineTo(size.width*.87f,size.height*.39f);lineTo(size.width*.55f,size.height*.39f);close()};drawPath(p,color) } }
