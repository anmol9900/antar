package com.kaaldhwani.antar

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.kaaldhwani.antar.ui.AntarRoot
import com.kaaldhwani.antar.ui.AntarTheme

class MainActivity : ComponentActivity() {
    private val core get() = (application as AntarApp).core
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        setContent { AntarTheme { AntarRoot(core, ::startSetup) } }
    }

    override fun onStart() {
        super.onStart()
        core.onVisible(true)
    }

    override fun onStop() {
        core.onVisible(false)
        super.onStop()
    }

    private fun startSetup() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        core.startSetup()
    }
}
