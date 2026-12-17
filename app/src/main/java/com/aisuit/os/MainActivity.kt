package com.aisuit.os

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sandbox = SandboxManager(applicationContext)
        val engine = AiAgentEngine(applicationContext, sandbox)
        setContent {
            AiSuitTheme {
                SuitApp(engine = engine, sandbox = sandbox)
            }
        }
    }
}
