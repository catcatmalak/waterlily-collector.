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
        EpisodeDialog(route, onDismiss = { selectedRoute = null }, onSave = { season, episode ->
            database.ensureEpisode(route.id, season, episode)
            database.createSnapshot()
            refresh++
        })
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
private fun EpisodeDialog(route: CollectorRoute, onDismiss: () -> Unit, onSave: (Int, Int) -> Unit) {
    var season by remember { mutableStateOf("1") }
    var episode by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${route.character} — ${route.path}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Число сезонов и эпизодов не зашито в приложение.")
                OutlinedTextField(season, { season = it.filter(Char::isDigit) }, label = { Text("Сезон") })
                OutlinedTextField(episode, { episode = it.filter(Char::isDigit) }, label = { Text("Эпизод") })
            }
        },
        confirmButton = {
            Button(onClick = {
                val s = season.toIntOrNull(); val e = episode.toIntOrNull()
                if (s != null && e != null && s > 0 && e > 0) onSave(s, e)
            }, enabled = (season.toIntOrNull() ?: 0) > 0 && (episode.toIntOrNull() ?: 0) > 0) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}
