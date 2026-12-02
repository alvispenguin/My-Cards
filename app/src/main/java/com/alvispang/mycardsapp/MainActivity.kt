package com.alvispang.mycardsapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.alvispang.mycardsapp.data.CardVisionRepository
import com.alvispang.mycardsapp.ui.MyCardsApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            val context = LocalContext.current
            val repository = remember { CardVisionRepository(context.applicationContext) }
            MyCardsApp(repository)
        }
    }
}
