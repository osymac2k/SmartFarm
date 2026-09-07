package kr.smartfarm.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import kr.smartfarm.android.ui.SmartFarmApp
import kr.smartfarm.android.ui.theme.SmartFarmTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            SmartFarmTheme {
                SmartFarmApp()
            }
        }
    }
}
