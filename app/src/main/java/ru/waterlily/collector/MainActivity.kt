package ru.waterlily.collector

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private enum class Section { ARCHIVE, COMPARE, SETTINGS }

class MainActivity : ComponentActivity() {
    private lateinit var database: CollectorDatabase
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        database = CollectorDatabase(this)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    CollectorApp(database, onSnapshot = { database.createSnapshot() != null })
                }
            }
        }
    }
    override fun onDestroy() {
        if (::database.isInitialized) database.close()
        super.onDestroy()
    }
}

@Composable
private fun CollectorApp(database: CollectorDatabase, onSnapshot: () -> Boolean) {
    var section by remember { mutableStateOf(Section.ARCHIVE) }
    var refresh by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    var showAddRoute by remember { mutableStateOf(false) }
    var selectedRoute by remember { mutableStateOf<CollectorRoute?>(null) }
    var selectedEpisode by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val counts = remember(refresh) { database.counts() }
    val routes = remember(refresh) { database.routes() }
    val results = remember(search, refresh) { database.search(search) }

    Scaffold(bottomBar = {
        NavigationBar {
            NavigationBarItem(selected = section == Section.ARCHIVE, onClick = { section = Section.ARCHIVE }, icon = {}, label = { Text("Архив сцен") })
            NavigationBarItem(selected = section == Section.COMPARE, onClick = { section = Section.COMPARE }, icon = {}, label = { Text("Сравнение") })
            NavigationBarItem(selected = section == Section.SETTINGS, onClick = { section = Section.SETTINGS }, icon = {}, label = { Text("Настройки") })
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Waterlily Collector", style = MaterialTheme.typography.headlineMedium)
            Text("Локальный архив прохождений «Водяной лилии».")
            when (section) {
                Section.ARCHIVE -> {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Состояние архива", style = MaterialTheme.typography.titleMedium)
                            Text("Маршрутов: ${counts.routes}")
                            Text("Сцен: ${counts.scenes} · выборов: ${counts.choices}")
                            Text("Персонажей: ${counts.characters}")
                            Text("Требуют проверки: ${counts.pendingReview}")
                        }
                    }
                    OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text("Поиск по архиву") })
                    if (search.isNotBlank()) {
                        Text("Результаты поиска", style = MaterialTheme.typography.titleMedium)
                        results.forEach { Text("• $it") }
                        if (results.isEmpty()) Text("Совпадений пока нет.")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { showAddRoute = true }) { Text("Добавить маршрут") }
                        OutlinedButton(onClick = { refresh++ }) { Text("Обновить") }
                    }
                    Text("Прохождения", style = MaterialTheme.typography.titleLarge)
                    routes.forEach { route ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("${route.character} — ${route.path}", style = MaterialTheme.typography.titleMedium)
                                Text("Откровение: максимум — обязательная цель")
                                OutlinedButton(onClick = { selectedRoute = route }) { Text("Открыть эпизоды") }
                            }
                        }
                    }
                }
                Section.COMPARE -> {
                    Text("Сравнение прохождений", style = MaterialTheme.typography.titleLarge)
                    Text("Сравнение будет строиться по собранным сценам, выборам и условиям. Пока архив пуст, сравнивать ещё нечего.")
                    routes.forEach { Text("• ${it.character} — ${it.path}") }
                }
                Section.SETTINGS -> {
                    Text("Настройки и сохранность", style = MaterialTheme.typography.titleLarge)
                    Text("Данные находятся в локальной SQLite-базе на этом устройстве. Сетевой отправки данных нет.")
                    Button(onClick = { if (onSnapshot()) refresh++ }) { Text("Создать версию базы") }
                    Text("Версии базы сохраняются во внутренней папке приложения.")
                    Text("Управление Iroke пока выключено: перед его включением нужны отдельные испытания распознавания и явные разрешения Android.")
                }
            }
        }
    }

    if (showAddRoute) AddRouteDialog(
        onDismiss = { showAddRoute = false },
        onAdd = { name, path ->
            runCatching { database.addRoute(name, path) }
            showAddRoute = false
            refresh++
        }
    )
    selectedRoute?.let { route ->
        EpisodesDialog(
            route = route,
            episodes = remember(refresh, route.id) { database.episodes(route.id) },
            onDismiss = { selectedRoute = null },
            onAdd = { season, episode ->
                database.ensureEpisode(route.id, season, episode)
                database.createSnapshot()
                refresh++
            },
            onOpen = { season, episode -> selectedEpisode = season to episode }
        )
    }
    val routeForEpisode = selectedRoute
    val episodeForDialog = selectedEpisode
    if (routeForEpisode != null && episodeForDialog != null) {
        EpisodeArchiveDialog(
            route = routeForEpisode,
            season = episodeForDialog.first,
            episode = episodeForDialog.second,
            scenes = remember(refresh, routeForEpisode.id, episodeForDialog) {
                database.scenes(routeForEpisode.id, episodeForDialog.first, episodeForDialog.second)
            },
            onDismiss = { selectedEpisode = null },
            onSaveScene = { key, title, type, summary, assetNote ->
                database.saveScene(routeForEpisode.id, episodeForDialog.first, episodeForDialog.second,
                    key, title, type, summary, assetNote)
                database.createSnapshot()
                refresh++
            }
        )
    }
}

@Composable
private fun AddRouteDialog(onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("Импульс") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новый маршрут") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Персонаж") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { path = "Импульс" }) { Text(if (path == "Импульс") "✓ Импульс" else "Импульс") }
                    OutlinedButton(onClick = { path = "Контроль" }) { Text(if (path == "Контроль") "✓ Контроль" else "Контроль") }
                }
                Text("Откровение по умолчанию считается обязательным максимумом.")
            }
        },
        confirmButton = { Button(onClick = { if (name.isNotBlank()) onAdd(name, path) }, enabled = name.isNotBlank()) { Text("Создать") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

@Composable
private fun EpisodesDialog(
    route: CollectorRoute,
    episodes: List<CollectorEpisode>,
    onDismiss: () -> Unit,
    onAdd: (Int, Int) -> Unit,
    onOpen: (Int, Int) -> Unit
) {
    var season by remember { mutableStateOf("1") }
    var episode by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${route.character} — ${route.path}") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Эпизоды маршрута", style = MaterialTheme.typography.titleMedium)
                if (episodes.isEmpty()) Text("Эпизоды пока не добавлены.")
                episodes.forEach { item ->
                    OutlinedButton(
                        onClick = { onOpen(item.season, item.episode) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Сезон ${item.season} · Эпизод ${item.episode} · ${if (item.status == "reviewed") "проверен" else "в работе"}")
                    }
                }
                Text("Добавить эпизод", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(season, { season = it.filter(Char::isDigit) }, label = { Text("Сезон") })
                OutlinedTextField(episode, { episode = it.filter(Char::isDigit) }, label = { Text("Эпизод") })
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val s = season.toIntOrNull()
                    val e = episode.toIntOrNull()
                    if (s != null && e != null && s > 0 && e > 0) onAdd(s, e)
                },
                enabled = (season.toIntOrNull() ?: 0) > 0 && (episode.toIntOrNull() ?: 0) > 0
            ) { Text("Добавить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}

@Composable
private fun EpisodeArchiveDialog(
    route: CollectorRoute,
    season: Int,
    episode: Int,
    scenes: List<CollectorScene>,
    onDismiss: () -> Unit,
    onSaveScene: (String, String, String, String, String) -> Unit
) {
    var showAddScene by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Сезон $season · Эпизод $episode") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("${route.character} — ${route.path}", style = MaterialTheme.typography.labelLarge)
                if (scenes.isEmpty()) Text("В этом эпизоде пока нет записанных сцен.")
                scenes.forEach { scene ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(scene.title.ifBlank { "Сцена без названия" }, style = MaterialTheme.typography.titleMedium)
                            Text("Тип: ${scene.type} · Ключ: ${scene.key}", style = MaterialTheme.typography.labelSmall)
                            if (scene.summary.isNotBlank()) Text(scene.summary)
                            if (scene.assetNote.isNotBlank()) Text("Материалы: ${scene.assetNote}")
                        }
                    }
                }
                Button(onClick = { showAddScene = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Добавить сцену")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово") } }
    )
    if (showAddScene) {
        AddSceneDialog(
            onDismiss = { showAddScene = false },
            onSave = { key, title, type, summary, assetNote ->
                onSaveScene(key, title, type, summary, assetNote)
                showAddScene = false
            }
        )
    }
}

@Composable
private fun AddSceneDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, String) -> Unit
) {
    var key by remember { mutableStateOf("scene_${System.currentTimeMillis()}") }
    var title by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("story") }
    var summary by remember { mutableStateOf("") }
    var assetNote by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новая сцена") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(title, { title = it }, label = { Text("Название сцены") })
                OutlinedTextField(key, { key = it }, label = { Text("Внутренний ключ") })
                OutlinedTextField(type, { type = it }, label = { Text("Тип сцены") })
                OutlinedTextField(summary, { summary = it }, label = { Text("Описание / заметка") }, minLines = 3)
                OutlinedTextField(assetNote, { assetNote = it }, label = { Text("Иллюстрации и материалы") })
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(key.trim(), title.trim(), type.trim().ifBlank { "story" }, summary.trim(), assetNote.trim()) },
                enabled = key.isNotBlank() && title.isNotBlank()
            ) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}
