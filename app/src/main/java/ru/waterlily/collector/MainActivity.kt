package ru.waterlily.collector

import android.os.Bundle
import android.os.Build
import android.media.projection.MediaProjectionManager
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.text.TextUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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

private data class LaunchableApp(val label: String, val packageName: String)

class MainActivity : ComponentActivity() {
    private lateinit var database: CollectorDatabase
    private val appPrefs by lazy { getSharedPreferences("collector_settings", MODE_PRIVATE) }
    private val screenCaptureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            val serviceIntent = Intent(this, ScreenCaptureOcrService::class.java).apply {
                putExtra(ScreenCaptureOcrService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenCaptureOcrService.EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
            else startService(serviceIntent)
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        database = CollectorDatabase(this)
        setContent {
            var selectedAppLabel by remember { mutableStateOf(appPrefs.getString("target_app_label", null)) }
            var selectedPackage by remember { mutableStateOf(appPrefs.getString("target_app_package", null)) }
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    CollectorApp(
                        database,
                        selectedAppLabel = selectedAppLabel,
                        selectedPackage = selectedPackage,
                        availableApps = loadLaunchableApps(),
                        onSelectApp = { app ->
                            appPrefs.edit()
                                .putString("target_app_label", app.label)
                                .putString("target_app_package", app.packageName)
                                .apply()
                            selectedAppLabel = app.label
                            selectedPackage = app.packageName
                        },
                        onSnapshot = { database.createSnapshot() != null },
                        onOpenAccessibilitySettings = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                        isObserverEnabled = isObserverEnabled(),
                        latestCapture = readLatestCapture(),
                        onRefreshObserver = { isObserverEnabled() to readLatestCapture() },
                        ocrCapture = readLatestOcr(),
                        onStartScreenCapture = {
                            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                            screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
                        },
                        onStopScreenCapture = { stopService(Intent(this, ScreenCaptureOcrService::class.java)) },
                        onRefreshOcr = { readLatestOcr() }
                    )
                }
            }
        }
    }
    private fun isObserverEnabled(): Boolean {
        val expected = "$packageName/${IrokeObserverService::class.java.name}"
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun readLatestCapture(): String {
        val file = java.io.File(filesDir, "iroke_observer.log")
        if (!file.exists()) return "Пока нет полученных событий."
        return runCatching { file.readLines().takeLast(8).joinToString("\n").takeLast(2400) }
            .getOrDefault("Не удалось прочитать журнал.")
    }

    private fun readLatestOcr(): String {
        val file = java.io.File(filesDir, "ocr_capture.log")
        if (!file.exists()) return "Пока нет распознанного текста."
        return runCatching { file.readText().takeLast(7000) }
            .getOrDefault("Не удалось прочитать журнал OCR.")
    }

    private fun loadLaunchableApps(): List<LaunchableApp> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .mapNotNull { info ->
                val packageName = info.activityInfo?.packageName ?: return@mapNotNull null
                val label = info.loadLabel(packageManager)?.toString()?.takeIf { it.isNotBlank() } ?: packageName
                LaunchableApp(label, packageName)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    override fun onDestroy() {
        if (::database.isInitialized) database.close()
        super.onDestroy()
    }
}

@Composable
private fun CollectorApp(
    database: CollectorDatabase,
    selectedAppLabel: String?,
    selectedPackage: String?,
    availableApps: List<LaunchableApp>,
    onSelectApp: (LaunchableApp) -> Unit,
    onSnapshot: () -> Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    isObserverEnabled: Boolean,
    latestCapture: String,
    onRefreshObserver: () -> Pair<Boolean, String>,
    ocrCapture: String,
    onStartScreenCapture: () -> Unit,
    onStopScreenCapture: () -> Unit,
    onRefreshOcr: () -> String
) {
    var section by remember { mutableStateOf(Section.ARCHIVE) }
    var refresh by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    var showAddRoute by remember { mutableStateOf(false) }
    var showAppPicker by remember { mutableStateOf(false) }
    var observerEnabled by remember { mutableStateOf(isObserverEnabled) }
    var captureText by remember { mutableStateOf(latestCapture) }
    var ocrText by remember { mutableStateOf(ocrCapture) }
    var selectedRoute by remember { mutableStateOf<CollectorRoute?>(null) }
    var selectedEpisode by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var selectedScene by remember { mutableStateOf<CollectorScene?>(null) }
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
                    Text("Подключение игры", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (selectedPackage == null) "Игра пока не выбрана."
                        else "Выбрано: ${selectedAppLabel ?: selectedPackage}\nПакет: $selectedPackage"
                    )
                    Button(onClick = { showAppPicker = true }) {
                        Text(if (selectedPackage == null) "Выбрать Iroke" else "Изменить приложение")
                    }
                    Text("Наблюдение за Iroke", style = MaterialTheme.typography.titleMedium)
                    Text(if (observerEnabled) "Служба наблюдения включена." else "Служба наблюдения выключена.")
                    Button(onClick = onOpenAccessibilitySettings, enabled = selectedPackage != null) {
                        Text("Открыть настройки специальных возможностей")
                    }
                    Text("В настройках Android включи «Waterlily — наблюдение за Iroke». Служба читает только доступные текстовые события выбранного приложения и хранит их на этом устройстве. Она не нажимает кнопки.")
                    Text("Последние полученные события", style = MaterialTheme.typography.titleMedium)
                    Text(captureText)
                    OutlinedButton(onClick = { val state = onRefreshObserver(); observerEnabled = state.first; captureText = state.second }) { Text("Проверить состояние и обновить журнал") }
                    Text("Распознавание текста с экрана", style = MaterialTheme.typography.titleMedium)
                    Text("После запуска Android покажет системный запрос на захват экрана. Выбери окно Iroke, если такая возможность будет предложена. Распознавание выполняется на устройстве; снимки экрана не сохраняются.")
                    Button(onClick = onStartScreenCapture, enabled = selectedPackage != null) { Text("Запустить распознавание экрана") }
                    OutlinedButton(onClick = onStopScreenCapture) { Text("Остановить распознавание") }
                    OutlinedButton(onClick = { ocrText = onRefreshOcr() }) { Text("Обновить распознанный текст") }
                    Text("Распознанный текст", style = MaterialTheme.typography.titleMedium)
                    Text(ocrText)
                }
            }
        }
    }

    if (showAppPicker) {
        AlertDialog(
            onDismissRequest = { showAppPicker = false },
            title = { Text("Выбери Iroke") },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (availableApps.isEmpty()) Text("Не удалось получить список приложений.")
                    availableApps.forEach { app ->
                        TextButton(
                            onClick = {
                                onSelectApp(app)
                                showAppPicker = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(app.label)
                                Text(app.packageName, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAppPicker = false }) { Text("Закрыть") } }
        )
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
            onOpenScene = { selectedScene = it },
            onSaveScene = { key, title, type, summary, assetNote ->
                database.saveScene(routeForEpisode.id, episodeForDialog.first, episodeForDialog.second,
                    key, title, type, summary, assetNote)
                database.createSnapshot()
                refresh++
            }
        )
    }

    selectedScene?.let { scene ->
        SceneDetailsDialog(
            scene = scene,
            choices = remember(refresh, scene.id) { database.sceneChoices(scene.id) },
            conditions = remember(refresh, scene.id) { database.sceneConditions(scene.id) },
            characters = remember(refresh, scene.id) { database.sceneCharacters(scene.id) },
            onDismiss = { selectedScene = null },
            onAddChoice = { prompt, selected, consequence, options ->
                val choiceId = database.saveChoice(scene.id, prompt, selected, consequence)
                options.filter { it.isNotBlank() }.forEach { database.addChoiceOption(choiceId, it) }
                database.createSnapshot(); refresh++
            },
            onAddCondition = { database.addSceneCondition(scene.id, it); database.createSnapshot(); refresh++ },
            onAddCharacter = { name, description ->
                val id = database.addCharacter(name, description); database.attachCharacter(scene.id, id)
                database.createSnapshot(); refresh++
            },
            onEdit = { title, type, summary, assets ->
                database.updateScene(scene.id, title, type, summary, assets); database.createSnapshot(); refresh++
            },
            onDelete = { database.deleteScene(scene.id); database.createSnapshot(); selectedScene = null; refresh++ },
            onDeleteChoice = { database.deleteChoice(it); database.createSnapshot(); refresh++ },
            onDeleteCondition = { database.deleteCondition(it); database.createSnapshot(); refresh++ },
            onVerifyCondition = { id, checked -> database.markConditionVerified(id, checked); database.createSnapshot(); refresh++ }
        )
    }

}


@Composable
private fun SceneDetailsDialog(
    scene: CollectorScene, choices: List<CollectorChoice>, conditions: List<CollectorCondition>,
    characters: List<CollectorCharacter>, onDismiss: () -> Unit,
    onAddChoice: (String, String, String, List<String>) -> Unit, onAddCondition: (String) -> Unit,
    onAddCharacter: (String, String) -> Unit, onEdit: (String, String, String, String) -> Unit,
    onDelete: () -> Unit, onDeleteChoice: (Long) -> Unit, onDeleteCondition: (Long) -> Unit,
    onVerifyCondition: (Long, Boolean) -> Unit
) {
    var editing by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf(scene.title) }; var type by remember { mutableStateOf(scene.type) }
    var summary by remember { mutableStateOf(scene.summary) }; var assets by remember { mutableStateOf(scene.assetNote) }
    var prompt by remember { mutableStateOf("") }; var selected by remember { mutableStateOf("") }
    var consequence by remember { mutableStateOf("") }; var options by remember { mutableStateOf("") }
    var condition by remember { mutableStateOf("") }; var character by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }; var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Карточка сцены") }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            if (editing) {
                OutlinedTextField(title, { title = it }, label = { Text("Название") })
                OutlinedTextField(type, { type = it }, label = { Text("Тип") })
                OutlinedTextField(summary, { summary = it }, label = { Text("Описание и заметки") }, minLines = 3)
                OutlinedTextField(assets, { assets = it }, label = { Text("Материалы") })
                Button(onClick = { onEdit(title, type, summary, assets); editing = false }) { Text("Сохранить изменения") }
            } else {
                Text(title, style = MaterialTheme.typography.titleMedium); Text("Ключ: ${scene.key} · $type")
                Text(summary); TextButton(onClick = { editing = true }) { Text("Редактировать сцену") }
            }
            Text("Персонажи", style = MaterialTheme.typography.titleMedium)
            characters.forEach { Text("• ${it.name}") }
            OutlinedTextField(character, { character = it }, label = { Text("Имя персонажа") })
            OutlinedTextField(description, { description = it }, label = { Text("Описание персонажа") })
            Button(enabled = character.isNotBlank(), onClick = { onAddCharacter(character, description); character = ""; description = "" }) { Text("Добавить персонажа к сцене") }
            Text("Выборы и варианты", style = MaterialTheme.typography.titleMedium)
            choices.forEach { c ->
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(8.dp)) {
                    Text(c.prompt); if (c.selected.isNotBlank()) Text("Выбрано: ${c.selected}")
                    if (c.consequence.isNotBlank()) Text("Последствие: ${c.consequence}")
                    c.options.forEach { Text("– ${it.text}") }
                    TextButton(onClick = { onDeleteChoice(c.id) }) { Text("Удалить выбор") }
                } }
            }
            OutlinedTextField(prompt, { prompt = it }, label = { Text("Текст выбора") })
            OutlinedTextField(options, { options = it }, label = { Text("Все варианты, каждый с новой строки") }, minLines = 2)
            OutlinedTextField(selected, { selected = it }, label = { Text("Выбранный вариант") })
            OutlinedTextField(consequence, { consequence = it }, label = { Text("Последствия") }, minLines = 2)
            Button(enabled = prompt.isNotBlank(), onClick = { onAddChoice(prompt, selected, consequence, options.lines()); prompt = ""; options = ""; selected = ""; consequence = "" }) { Text("Сохранить выбор") }
            Text("Условия открытия", style = MaterialTheme.typography.titleMedium)
            conditions.forEach { c ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${if (c.verified) "✓" else "○"} ${c.text}", modifier = Modifier.weight(1f))
                    TextButton(onClick = { onVerifyCondition(c.id, !c.verified) }) { Text("Проверить") }
                    TextButton(onClick = { onDeleteCondition(c.id) }) { Text("×") }
                }
            }
            OutlinedTextField(condition, { condition = it }, label = { Text("Новое условие") })
            Button(enabled = condition.isNotBlank(), onClick = { onAddCondition(condition); condition = "" }) { Text("Добавить условие") }
            TextButton(onClick = { confirmDelete = true }) { Text("Удалить сцену") }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } })
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Удалить сцену?") },
        text = { Text("Связанные выборы и условия также будут удалены. Это нельзя отменить.") },
        confirmButton = { Button(onClick = onDelete) { Text("Удалить") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Отмена") } })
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
    onOpenScene: (CollectorScene) -> Unit,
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
                            OutlinedButton(onClick = { onOpenScene(scene) }) { Text("Открыть карточку сцены") }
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
