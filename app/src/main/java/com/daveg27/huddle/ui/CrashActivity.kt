package com.daveg27.huddle.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.daveg27.huddle.LocationService
import kotlinx.coroutines.delay

/** Full-screen "Were you in a crash?" countdown. */
class CrashActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var left by remember { mutableStateOf(secondsLeft()) }
            LaunchedEffect(Unit) {
                while (true) { left = secondsLeft(); if (left <= 0) { finish(); break }; delay(500) }
            }
            Column(Modifier.fillMaxSize().background(Color(0xFF8E1B10)).systemBarsPadding().padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Spacer(Modifier.height(30.dp))
                Text("Were you in a crash?", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text("Your family will be sent your location in", color = Color.White, fontSize = 18.sp, textAlign = TextAlign.Center)
                Text("$left", color = Color.White, fontSize = 96.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Button({ LocationService.send(this@CrashActivity, LocationService.ACTION_CRASH_OK); finish() },
                    Modifier.fillMaxWidth().height(72.dp), shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) { Text("I'm OK", fontSize = 24.sp, fontWeight = FontWeight.Bold) }
                OutlinedButton({ LocationService.send(this@CrashActivity, LocationService.ACTION_CRASH_HELP); finish() },
                    Modifier.fillMaxWidth().height(60.dp), shape = RoundedCornerShape(18.dp)) { Text("Alert my family now", color = Color.White, fontSize = 18.sp) }
                OutlinedButton({
                    LocationService.send(this@CrashActivity, LocationService.ACTION_CRASH_HELP)
                    startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:999"))); finish()
                }, Modifier.fillMaxWidth().height(60.dp), shape = RoundedCornerShape(18.dp)) { Text("Call 999", color = Color.White, fontSize = 18.sp) }
            }
        }
    }

    private fun secondsLeft(): Int {
        val d = LocationService.crashDeadline
        return if (d == 0L) 0 else ((d - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0)
    }
}
