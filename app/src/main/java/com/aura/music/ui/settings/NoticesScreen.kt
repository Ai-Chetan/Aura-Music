package com.aura.music.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.aura.music.ui.components.AuraTopBar

@Composable
internal fun NoticesScreen(onBack: () -> Unit) {
    val assets = LocalContext.current.assets
    val files = remember(assets) {
        assets.list("notices").orEmpty().sortedBy { if (it == "Read-me.txt") "" else it }
    }
    var document by rememberSaveable { mutableStateOf<String?>(null) }
    val back = { if (document == null) onBack() else document = null }
    BackHandler(onBack = back)
    Surface(modifier = Modifier.fillMaxSize()) {
        Column {
            AuraTopBar(title = "Open-source notices", onBack = back)
            val name = document
            key(name) {
                val paragraphs = remember(name) {
                    name?.let { assets.open("notices/$it").bufferedReader().use { reader ->
                        reader.readText().trim().split(Regex("\\r?\\n\\s*\\r?\\n"))
                    } }.orEmpty()
                }
                LazyColumn {
                    if (name == null) {
                        items(files) { file ->
                            Text(file.removeSuffix(".txt"), Modifier.fillMaxWidth()
                                .clickable { document = file }.padding(16.dp))
                        }
                    } else {
                        items(paragraphs) { paragraph ->
                            SelectionContainer { Text(paragraph, Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
                        }
                    }
                }
            }
        }
    }
}
