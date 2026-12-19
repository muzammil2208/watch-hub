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
                        "Watch Hub reads the health data your watch saves in Health Connect " +
                            "(steps, distance, calories, heart rate, sleep, blood oxygen and VO2 max) " +
                            "to show it in the app and in home screen widgets.\n\n" +
                            "It reads your data and never changes or deletes what other apps saved. The only thing it writes " +
                            "is steps you add by hand, which you can delete again from Watch Hub or Health Connect. " +
                            "It does not send your data anywhere: everything stays on this phone.\n\n" +
                            "Background access lets the widgets refresh about every 15 minutes while the app is closed.",
                        color = Palette.Muted, fontSize = 15.sp,
                    )
                }
            }
        }
    }
}
