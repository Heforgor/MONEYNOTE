package com.heforgor.moneynote

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModelProvider
import com.heforgor.moneynote.ledger.LedgerModel
import androidx.compose.ui.tooling.preview.Preview
import com.heforgor.moneynote.ui.MoneyNoteApp
import com.heforgor.moneynote.ui.theme.MONEYNOTETheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        val ledger = ViewModelProvider(this)[LedgerModel::class.java]
        setContent {
            MONEYNOTETheme {
                MoneyNoteApp(versionName, ledger)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun MoneyNotePreview() {
    MONEYNOTETheme {
        MoneyNoteApp("1.0")
    }
}
