package dev.yoann.githubtrend

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.yoann.githubtrend.data.AndroidData
import dev.yoann.githubtrend.ui.App

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AndroidData.directory = filesDir.absolutePath
        AndroidData.context = applicationContext
        enableEdgeToEdge()
        setContent { App() }
    }
}
