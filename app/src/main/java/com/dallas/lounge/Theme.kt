package com.dallas.lounge

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Same palette as Cable TV, so moving between the two feels like one product. */
object Ink {
    val Bg = Color(0xFF0D0F13)
    val Surface = Color(0xFF171A20)
    val Surface2 = Color(0xFF20242C)
    val Text = Color(0xFFF3F4F6)
    val Text2 = Color(0xFFB3B9C4)
    val Text3 = Color(0xFF7D8594)
    val Accent = Color(0xFFF6A723)
    val Ember = Color(0xFFE2572B)
    val Live = Color(0xFFFF5252)
    val Teal = Color(0xFF1F6F78)
    val Glass = Color(0x1AFFFFFF)
    val Focus = Color.White
}

val Figtree = FontFamily(
    Font(R.font.figtree_regular, FontWeight.Normal),
    Font(R.font.figtree_medium, FontWeight.Medium),
    Font(R.font.figtree_semibold, FontWeight.SemiBold),
    Font(R.font.figtree_bold, FontWeight.Bold),
    Font(R.font.figtree_extrabold, FontWeight.ExtraBold),
)

/** Sized for Android TV's 960 by 540 dp screen. */
object Type {
    val Clock = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.ExtraBold, fontSize = 60.sp, lineHeight = 62.sp, letterSpacing = (-2).sp)
    val Meridiem = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.Bold, fontSize = 16.sp, letterSpacing = 1.sp)
    val Date = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, letterSpacing = 2.4.sp)
    val Hero = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, lineHeight = 32.sp, letterSpacing = (-0.6).sp)
    val Title = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, lineHeight = 24.sp, letterSpacing = (-0.2).sp)
    val Body = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 19.sp)
    val Label = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 17.sp)
    val Section = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 2.4.sp)
    val Badge = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp, letterSpacing = 1.2.sp)
}
