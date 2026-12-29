package com.sportcamhud.app.gopro

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sportcamhud.app.HudViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GoProMediaDialog(vm: HudViewModel, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var media by remember { mutableStateOf<List<GoProMedia>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var token by remember { mutableStateOf<String?>(GoProCloud.token()) }
    var login by remember { mutableStateOf(token == null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var search by remember { mutableStateOf("") }

    fun refresh() {
        val t = token ?: return
        loading = true; error = null
        scope.launch {
            try {
                media = withContext(Dispatchers.IO) { GoProCloud.list(t) }
                selected = selected.intersect(media.map { it.id }.toSet())
                login = false
            } catch (e: GoProSessionExpired) { token = null; login = true; error = e.message }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { error = "Nie udało się wczytać GoPro Media. Sprawdź połączenie lub zaloguj się ponownie." }
            finally { loading = false }
        }
    }
    LaunchedEffect(Unit) { if (token != null) refresh() }
    DisposableEffect(Unit) { onDispose { web?.destroy() } }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(12.dp), shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("GoPro Media", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("Zamknij") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (login) {
                    Text("Zaloguj się na stronie GoPro, następnie wybierz „Otwórz bibliotekę”. Hasło wpisujesz wyłącznie na stronie GoPro.")
                    AndroidView(modifier = Modifier.weight(1f).fillMaxWidth(), factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            CookieManager.getInstance().setAcceptCookie(true)
                            webViewClient = WebViewClient()
                            loadUrl(GoProCloud.LIBRARY)
                            web = this
                        }
                    })
                    Button(onClick = {
                        CookieManager.getInstance().flush()
                        token = GoProCloud.token()
                        if (token == null) error = "Nie wykryto sesji. Zakończ logowanie na stronie GoPro."
                        else refresh()
                    }, enabled = !loading) { Text("Otwórz bibliotekę") }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { refresh() }, enabled = !loading) { Text("Odśwież") }
                        TextButton(onClick = { login = true; error = null }, enabled = !loading) { Text("Logowanie") }
                    }
                    OutlinedTextField(value = search, onValueChange = { search = it }, label = { Text("Nazwa filmu lub data") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = vm.goProAutoExport, onCheckedChange = vm::changeGoProAutoExport)
                        Text("Automatyczny eksport (Garmin FIT + domyślny preset)")
                    }
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    val visible = media.filter { search.isBlank() || it.filename.contains(search,true) || it.capturedAt.contains(search,true) }
                    Text("Zaznaczono: ${selected.size} / ${media.size}")
                    LazyColumn(Modifier.weight(1f)) {
                        items(visible, key = { it.id }) { item ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = item.id in selected, onCheckedChange = { checked ->
                                    selected = if (checked) selected + item.id else selected - item.id
                                })
                                Column(Modifier.weight(1f)) {
                                    Text(item.filename)
                                    Text("${item.capturedAt.take(19)} · ${if(item.bytes>0) "${item.bytes/1048576} MB" else "?"} · ${item.chapters} pl.", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    if (vm.goProAutoExport && !vm.garminConnected) Text("Najpierw połącz Garmin Connect w Ustawieniach.", color = MaterialTheme.colorScheme.error)
                    Button(onClick = {
                        val t = token ?: return@Button
                        vm.downloadGoPro(t, media.filter { it.id in selected })
                        onClose()
                    }, enabled = !loading && selected.isNotEmpty() && (!vm.goProAutoExport || vm.garminConnected)) {
                        Text(if(vm.goProAutoExport) "Ściągnij i eksportuj" else "Ściągnij i wczytaj")
                    }
                }
            }
        }
    }
}
