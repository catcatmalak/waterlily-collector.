package ru.waterlily.collector

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

private const val PREFS_NAME = "waterlily_collector"
private const val STATE_KEY = "route_state"
private const val EPISODE_COUNT = 20

data class RouteProgress(
    val character: String,
    val path: String,
    val completedEpisodes: Set<Int> = emptySet(),
    val revelationMaxed: Boolean = false,
    val notes: String = ""
) {
    val title: String get() = "$character — $path"
    val percent: Int get() = (completedEpisodes.size * 100) / EPISODE_COUNT
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val routes = mutableStateListOf<RouteProgress>().apply {
            addAll(loadRoutes(prefs.getString(STATE_KEY, null)))
        }

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    CollectorScreen(
                        routes = routes,
                        onSave = {
                            prefs.edit().putString(STATE_KEY, encodeRoutes(routes)).apply()
                        }
                    )
                }
            }
        }
    }
}

private fun defaultRoutes(): List<RouteProgress> {
    val characters = listOf("Деклан", "Тиффани", "Фабиан", "Луна", "Эмма", "Ксавье")
    return characters.flatMap { character ->
        listOf(
            RouteProgress(character, "Импульс"),
            RouteProgress(character, "Контроль")
        )
    }
}

private fun loadRoutes(raw: String?): List<RouteProgress> {
    if (raw.isNullOrBlank()) return defaultRoutes()
    return runCatching {
        val array = JSONArray(raw)
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val episodes = item.optJSONArray("episodes") ?: JSONArray()
            val completed = (0 until episodes.length()).mapNotNull { i ->
                episodes.optInt(i).takeIf { it in 1..EPISODE_COUNT }
            }.toSet()
            RouteProgress(
                character = item.optString("character"),
                path = item.optString("path"),
                completedEpisodes = completed,
                revelationMaxed = item.optBoolean("revelationMaxed"),
                notes = item.optString("notes")
            )
        }.ifEmpty { defaultRoutes() }
    }.getOrElse { defaultRoutes() }
}

private fun encodeRoutes(routes: List<RouteProgress>): String {
    val array = JSONArray()
    routes.forEach { route ->
        array.put(
            JSONObject()
                .put("character", route.character)
                .put("path", route.path)
                .put("episodes", JSONArray(route.completedEpisodes.sorted()))
                .put("revelationMaxed", route.revelationMaxed)
                .put("notes", route.notes)
        )
    }
    return array.toString()
}

@Composable
private fun CollectorScreen(
    routes: MutableList<RouteProgress>,
    onSave: () -> Unit
) {
    var selectedIndex by remember { mutableStateOf<Int?>(null) }
    val completedRoutes = routes.count { it.completedEpisodes.size == EPISODE_COUNT }
    val revelationRoutes = routes.count { it.revelationMaxed }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Waterlily Collector", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Локальный журнал прохождений истории «Водяная лилия». Данные хранятся на этом устройстве.",
            style = MaterialTheme.typography.bodyMedium
        )
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Общий прогресс", style = MaterialTheme.typography.titleMedium)
                Text("Маршрутов: ${routes.size}")
                Text("Полностью пройдено: $completedRoutes")
                Text("Откровение отмечено как максимальное: $revelationRoutes из ${routes.size}")
            }
        }
        Text("Маршруты", style = MaterialTheme.typography.titleLarge)
        routes.forEachIndexed { index, route ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text(route.title, style = MaterialTheme.typography.titleMedium)
                    Text("Эпизоды: ${route.completedEpisodes.size}/$EPISODE_COUNT · ${route.percent}%")
                    Text("Откровение: ${if (route.revelationMaxed) "максимум отмечен" else "не отмечено"}")
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(onClick = { selectedIndex = index }) {
                        Text("Открыть маршрут")
                    }
                }
            }
        }
        Text(
            "Важно: приложение пока не подключается к Iroke и не меняет игровые сохранения.",
            style = MaterialTheme.typography.bodySmall
        )
    }

    selectedIndex?.let { index ->
        val route = routes[index]
        RouteDialog(
            route = route,
            onDismiss = { selectedIndex = null },
            onUpdate = { updated ->
                routes[index] = updated
                onSave()
            }
        )
    }
}

@Composable
private fun RouteDialog(
    route: RouteProgress,
    onDismiss: () -> Unit,
    onUpdate: (RouteProgress) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(route.title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Отмечай эпизоды по мере прохождения.")
                (1..EPISODE_COUNT).forEach { episode ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = episode in route.completedEpisodes,
                            onCheckedChange = { checked ->
                                val next = route.completedEpisodes.toMutableSet()
                                if (checked) next.add(episode) else next.remove(episode)
                                onUpdate(route.copy(completedEpisodes = next))
                            }
                        )
                        Text("Эпизод $episode")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = route.revelationMaxed,
                        onCheckedChange = { onUpdate(route.copy(revelationMaxed = it)) }
                    )
                    Text("Откровение достигло максимума")
                }
                Text("Заметки к маршруту", style = MaterialTheme.typography.titleSmall)
                androidx.compose.material3.OutlinedTextField(
                    value = route.notes,
                    onValueChange = { onUpdate(route.copy(notes = it)) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    placeholder = { Text("Условия, наблюдения, отличия ветки…") }
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Готово") }
        }
    )
}
