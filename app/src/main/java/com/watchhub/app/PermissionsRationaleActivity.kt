package com.watchhub.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchhub.app.ui.Palette
import com.watchhub.app.ui.WatchHubTheme

/** Shown by Health Connect when the user asks why this app wants their data. Required by Health Connect. */
class PermissionsRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            WatchHubTheme {
                Column(
                    Modifier.fillMaxSize().background(Palette.Bg).safeDrawingPadding().padding(24.dp)
                ) {
                    Text("How Watch Hub uses your data", color = Palette.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "Watch Hub connects to your CMF Watch Pro 2 over Bluetooth and saves what the watch " +
                            "records in Health Connect: steps, distance, active calories, heart rate, resting heart rate, " +
                            "blood oxygen, sleep and workouts. It also saves steps you add by hand. It reads Health Connect " +
                            "to show your data in the app and in home screen widgets, including data other apps saved " +
                            "(such as Nothing X), but never changes or deletes other apps' records.\n\n" +
                            "Your health data stays on this phone. The only thing sent over the internet is for weather, " +
                            "and only if you turn weather on: a location rounded to about 1 km, or a city you type, goes to Open-Meteo.\n\n" +
                            "Background access lets the widgets and the watch sync update while the app is closed.",
                        color = Palette.Muted, fontSize = 15.sp,
                    )
                }
            }
        }
    }
}
