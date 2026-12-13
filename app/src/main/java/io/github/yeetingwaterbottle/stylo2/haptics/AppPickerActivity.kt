package io.github.yeetingwaterbottle.stylo2.haptics

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import click.erikaalk.coloroskit.CoTheme
import click.erikaalk.coloroskit.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AppPickerActivity : ComponentActivity() {
    private val prefs by lazy { Prefs(this) }
    private data class App(val info: ApplicationInfo, val name: String) {
        val pkg get() = info.packageName
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { CoTheme { Picker() } }
    }

    private fun load(): List<App> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val packages = packageManager.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName }.toSet()
        val inputMethods = getSystemService(InputMethodManager::class.java).inputMethodList.map { it.packageName }.toSet()
        val selected = prefs.whitelist
        val visible = packages + inputMethods + selected - packageName
        return packageManager.getInstalledApplications(0).filter { it.packageName in visible }.map { info ->
            val label = info.loadLabel(packageManager).toString()
            App(info, if (info.packageName in inputMethods) "$label（输入法）" else label)
        }.sortedWith(compareByDescending<App> { it.pkg in selected }.thenBy { it.name.lowercase() })
    }

    @Composable
    private fun Picker() {
        var query by rememberSaveable { mutableStateOf("") }
        var allowed by remember { mutableStateOf(prefs.whitelist) }
        val apps by produceState<List<App>?>(null) { value = withContext(Dispatchers.IO) { load() } }
        val visible = remember(apps, query) {
            val key = query.trim()
            apps?.filter { it.name.contains(key, true) || it.pkg.contains(key, true) }.orEmpty()
        }
        Paper("允许震感的应用", back = { finish() }) {
            item { CoSearchBar(query, { query = it }, hint = "搜索应用或输入法") }
            if (apps == null) item { Box(Modifier.fillMaxWidth(), Alignment.Center) { CoLoading() } }
            else if (visible.isEmpty()) item { CoListItem("没有找到应用", CoCardPosition.Full) }
            items(visible, key = { it.pkg }) { app ->
                CoListItem(app.name, CoCardPosition.Full, summary = app.pkg, leading = {
                    val icon by produceState<ImageBitmap?>(null, app.pkg) {
                        value = withContext(Dispatchers.IO) { app.info.loadIcon(packageManager).toBitmap(112, 112).asImageBitmap() }
                    }
                    Box(Modifier.size(36.dp)) { icon?.let { Image(it, null, Modifier.fillMaxSize()) } }
                }, trailing = CoTrailing.CheckBox(app.pkg in allowed) { on ->
                    prefs.toggle(app.pkg, on)
                    allowed = prefs.whitelist
                    PenHapticsService.reevaluate()
                })
            }
        }
    }
}
