package de.adis.ai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

@OptIn(ExperimentalTextApi::class)
private val AdisFont=FontFamily(
    Font(R.font.manrope,FontWeight.Normal,variationSettings=FontVariation.Settings(FontVariation.weight(450))),
    Font(R.font.manrope,FontWeight.Medium,variationSettings=FontVariation.Settings(FontVariation.weight(525))),
    Font(R.font.manrope,FontWeight.SemiBold,variationSettings=FontVariation.Settings(FontVariation.weight(615))),
    Font(R.font.manrope,FontWeight.Bold,variationSettings=FontVariation.Settings(FontVariation.weight(700)))
)
val AdisTypography=Typography().let { base->base.copy(
    displayLarge=base.displayLarge.copy(fontFamily=AdisFont),displayMedium=base.displayMedium.copy(fontFamily=AdisFont),displaySmall=base.displaySmall.copy(fontFamily=AdisFont),
    headlineLarge=base.headlineLarge.copy(fontFamily=AdisFont),headlineMedium=base.headlineMedium.copy(fontFamily=AdisFont),headlineSmall=base.headlineSmall.copy(fontFamily=AdisFont),
    titleLarge=base.titleLarge.copy(fontFamily=AdisFont),titleMedium=base.titleMedium.copy(fontFamily=AdisFont),titleSmall=base.titleSmall.copy(fontFamily=AdisFont),
    bodyLarge=TextStyle(fontFamily=AdisFont,fontSize=16.sp),bodyMedium=TextStyle(fontFamily=AdisFont,fontSize=14.sp,lineHeight=22.sp),bodySmall=TextStyle(fontFamily=AdisFont,fontSize=12.sp,lineHeight=18.sp),
    labelLarge=base.labelLarge.copy(fontFamily=AdisFont,fontWeight=FontWeight.SemiBold),labelMedium=base.labelMedium.copy(fontFamily=AdisFont),labelSmall=base.labelSmall.copy(fontFamily=AdisFont)
)}

fun formatBytes(value:Long):String=when{
    value>=1024L*1024*1024->String.format(Locale.getDefault(),"%.1f GB",value/(1024.0*1024*1024))
    value>=1024L*1024->String.format(Locale.getDefault(),"%.1f MB",value/(1024.0*1024))
    value>=1024->String.format(Locale.getDefault(),"%.1f KB",value/1024.0)
    else->"$value B"
}

/** Small consistent line icons; no large icon-library dependency. */
@Composable fun LineIcon(kind:String,modifier:Modifier=Modifier,color:Color=MaterialTheme.colorScheme.onSurfaceVariant,label:String?=null){
    Canvas(modifier.size(22.dp).then(if(label!=null)Modifier.semantics{contentDescription=label}else Modifier)){
        val w=size.width/24f;val h=size.height/24f;val stroke=1.55.dp.toPx()
        fun point(x:Float,y:Float)=Offset(x*w,y*h)
        fun line(a:Float,b:Float,c:Float,d:Float)=drawLine(color,point(a,b),point(c,d),stroke,StrokeCap.Round)
        fun box(x:Float,y:Float,width:Float,height:Float)=drawRoundRect(color,point(x,y),Size(width*w,height*h),CornerRadius(2*w),style=Stroke(stroke))
        when(kind){
            "grid"->for(x in listOf(6.5f,17.5f))for(y in listOf(6.5f,17.5f))drawCircle(color,3.8f*w,point(x,y),style=Stroke(stroke))
            "wave"->listOf(3f,8f,10f,6f,3f).forEachIndexed{i,v->line(3f+i*4.5f,12f-v,3f+i*4.5f,12f+v)}
            "menu"->{line(3f,8f,21f,8f);line(3f,16f,15f,16f)}
            "laptop"->{box(4f,4f,16f,12f);line(4f,16f,2f,20f);line(20f,16f,22f,20f);line(2f,20f,22f,20f)}
            "folder"->{val p=Path().apply{moveTo(3*w,7*h);lineTo(9*w,7*h);lineTo(11*w,9*h);lineTo(21*w,9*h);lineTo(21*w,19*h);lineTo(3*w,19*h);close()};drawPath(p,color,style=Stroke(stroke));line(3f,7f,3f,5f);line(3f,5f,9f,5f);line(9f,5f,11f,7f)}
            "image"->{box(3f,3f,18f,18f);drawCircle(color,1.4f*w,point(8f,8f));line(4f,18f,10f,12f);line(10f,12f,14f,16f);line(14f,16f,17f,13f);line(17f,13f,20f,17f)}
            "storage"->{box(3f,3f,18f,7f);box(3f,14f,18f,7f);drawCircle(color,w,point(17f,6.5f));drawCircle(color,w,point(17f,17.5f))}
            "memory"->{box(5f,5f,14f,14f);for(v in listOf(8f,12f,16f)){line(v,2f,v,5f);line(v,19f,v,22f);line(2f,v,5f,v);line(19f,v,22f,v)};box(9f,9f,6f,6f)}
            "terminal"->{box(2.5f,4f,19f,16f);line(6f,9f,9f,12f);line(9f,12f,6f,15f);line(12f,15f,17f,15f)}
            "copy"->{box(8f,8f,12f,13f);line(5f,16f,4f,16f);line(4f,16f,4f,3f);line(4f,3f,15f,3f);line(15f,3f,15f,5f)}
            "chevron"->{line(9f,6f,15f,12f);line(15f,12f,9f,18f)}
            "back"->{line(15f,6f,9f,12f);line(9f,12f,15f,18f)}
            "check"->{line(5f,12f,10f,17f);line(10f,17f,20f,6f)}
            "trash"->{box(6f,7f,12f,14f);line(4f,6f,20f,6f);line(9f,3f,15f,3f);line(10f,10f,10f,17f);line(14f,10f,14f,17f)}
            "download"->{line(12f,3f,12f,15f);line(7f,10f,12f,15f);line(12f,15f,17f,10f);line(4f,17f,4f,21f);line(4f,21f,20f,21f);line(20f,21f,20f,17f)}
            "retry"->{drawArc(color,40f,290f,false,point(4f,4f),Size(16*w,16*h),style=Stroke(stroke));line(19f,3f,19f,9f);line(19f,9f,13f,9f)}
            "sound"->{line(4f,10f,8f,10f);line(8f,10f,13f,6f);line(13f,6f,13f,18f);line(13f,18f,8f,14f);line(8f,14f,4f,14f);line(4f,14f,4f,10f);drawArc(color,-50f,100f,false,point(9f,4f),Size(12*w,16*h),style=Stroke(stroke))}
            "dots"->{for(x in listOf(5f,12f,19f))drawCircle(color,1.4f*w,point(x,12f))}
            else->{box(5f,3f,14f,18f);line(8f,9f,16f,9f);line(8f,13f,16f,13f);line(8f,17f,13f,17f)}
        }
    }
}
