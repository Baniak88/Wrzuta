package pl.wrzuta

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal fun sectionLabel(id: String) = when (id) {
    HomeSection.HERO -> R.string.hero_banner
    HomeSection.PROMO -> R.string.promo_title
    HomeSection.POPULAR -> R.string.popular
    HomeSection.CONTINUE -> R.string.continue_watching
    HomeSection.CHANNELS -> R.string.channels
    HomeSection.SHORTS -> R.string.shorts
    else -> R.string.recommended
}

/** Full settings page: appearance, language, playback, start screen and the home screen layout. */
@Composable
internal fun SettingsScreen(
    model: WrzutaModel,
    theme: Int,
    onTheme: (Int) -> Unit,
    language: String,
    onLanguage: (String) -> Unit,
    region: String,
    onRegion: (String) -> Unit,
    autoplay: Boolean,
    onAutoplay: (Boolean) -> Unit,
    startTab: String,
    tabs: List<Pair<String, Int>>,
    onStartTab: (String) -> Unit,
    sections: List<HomeSection>,
    onSections: (List<HomeSection>) -> Unit,
    onLink: () -> Unit,
    onBack: () -> Unit
) {
    val options = LocalOptions.current
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
            Text(stringResource(R.string.settings), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                SettingsCard(stringResource(R.string.theme)) {
                    ChipRow(listOf(R.string.system, R.string.light, R.string.dark).map { stringResource(it) } + "AMOLED", theme, onTheme)
                    Text(stringResource(R.string.accent))
                    ChipRow(stringArrayResource(R.array.palette).toList(), options.accent) {
                        model.customize(options.copy(accent = it))
                    }
                    Text(stringResource(R.string.thumbnails))
                    ChipRow(stringArrayResource(R.array.sizes).toList(), options.size) {
                        model.customize(options.copy(size = it))
                    }
                    Toggle(stringResource(R.string.motion), "motion" !in options.hidden) { model.customize(options.toggle("motion")) }
                    Toggle("Ambient Mode", options.ambient) { model.customize(options.copy(ambient = !options.ambient)) }
                }
            }
            item {
                SettingsCard(stringResource(R.string.navigation)) {
                    Tab.entries.drop(1).forEach { tab ->
                        Toggle(stringResource(tab.label), tab.name !in options.hidden) { model.customize(options.toggle(tab.name)) }
                    }
                }
            }
            item {
                SettingsCard(stringResource(R.string.categories)) {
                    FlowRowCompat {
                        categoryLabels.forEachIndexed { i, id ->
                            if (i > 0) GreenChip(stringResource(id), "category$i" !in options.hidden) {
                                model.selectCategory("")
                                model.customize(options.toggle("category$i"))
                            }
                        }
                    }
                }
            }
            item {
                SettingsCard(stringResource(R.string.recommended)) {
                    Text(stringResource(R.string.reset_hint))
                    TextButton({ model.customize(options.copy(resetAt = System.currentTimeMillis())) }) {
                        Text(stringResource(R.string.reset_profile))
                    }
                    options.blocked.forEach { url ->
                        TextButton({ model.customize(options.copy(blocked = options.blocked - url)) }) {
                            Text(stringResource(R.string.unblock_channel, url.substringAfterLast('/')))
                        }
                    }
                }
            }
            item {
                val tags = listOf("", "pl", "en")
                SettingsCard(stringResource(R.string.language)) {
                    ChipRow(listOf(stringResource(R.string.system), "Polski", "English"),
                        tags.indexOf(language).coerceAtLeast(0)) { onLanguage(tags[it]) }
                }
            }
            item {
                SettingsCard(stringResource(R.string.region)) {
                    Text(stringResource(R.string.region_hint), color = Muted, style = MaterialTheme.typography.bodySmall)
                    val codes = listOf("") + regions
                    val auto = stringResource(R.string.region_auto,
                        android.content.res.Resources.getSystem().configuration.locales[0].displayCountry)
                    ChipRow(codes.map { if (it.isEmpty()) auto else regionName(it) }, codes.indexOf(region).coerceAtLeast(0)) {
                        onRegion(codes[it])
                    }
                }
            }
            item {
                SettingsCard(stringResource(R.string.playback)) {
                    Row(Modifier.fillMaxWidth().clickable { onAutoplay(!autoplay) }, verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.autoplay), Modifier.weight(1f))
                        Switch(autoplay, onAutoplay, colors = SwitchDefaults.colors(checkedTrackColor = Green, checkedThumbColor = Color.White))
                    }
                    Toggle(stringResource(R.string.use_mirrors), "mirrors" !in options.hidden) { model.customize(options.toggle("mirrors")) }
                    Text(stringResource(R.string.use_mirrors_hint), color = Muted, style = MaterialTheme.typography.bodySmall)
                    Toggle(stringResource(R.string.use_embed), "embed" !in options.hidden) { model.customize(options.toggle("embed")) }
                }
            }
            item {
                SettingsCard(stringResource(R.string.start_screen)) {
                    ChipRow(tabs.map { stringResource(it.second) }, tabs.indexOfFirst { it.first == startTab }.coerceAtLeast(0)) {
                        onStartTab(tabs[it].first)
                    }
                }
            }
            item {
                SettingsCard(stringResource(R.string.home_layout)) {
                    Text(stringResource(R.string.home_layout_hint), color = Muted, style = MaterialTheme.typography.bodySmall)
                }
            }
            itemsIndexed(sections, key = { _, section -> section.id }) { index, section ->
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(sectionLabel(section.id)), Modifier.weight(1f),
                            color = if (section.visible) MaterialTheme.colorScheme.onSurface else Muted)
                        IconButton({ onSections(sections.move(index, -1)) }, enabled = index > 0) {
                            Icon(Icons.Filled.KeyboardArrowUp, stringResource(R.string.move_up))
                        }
                        IconButton({ onSections(sections.move(index, 1)) }, enabled = index < sections.lastIndex) {
                            Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.move_down))
                        }
                        Switch(section.visible, { visible ->
                            onSections(sections.mapIndexed { i, item -> if (i == index) item.copy(visible = visible) else item })
                        }, colors = SwitchDefaults.colors(checkedTrackColor = Green, checkedThumbColor = Color.White))
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillAction(stringResource(R.string.reset_layout), null, { onSections(HomeSection.defaults) })
                    PillAction(stringResource(R.string.open_link), null, onLink)
                }
            }
        }
    }
}

/** Regions offered for trending, categories and search results. */
private val regions = listOf("PL", "US", "GB", "DE", "FR", "IT", "ES", "NL", "UA", "CZ", "SK", "SE", "NO", "DK", "IE",
    "AT", "CH", "BE", "PT", "CA", "AU", "BR", "MX", "IN", "JP", "KR", "TR")

private fun regionName(code: String) = "${flag(code)} ${java.util.Locale("", code).displayCountry}"

private fun flag(code: String) = code.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")

private fun <T> List<T>.move(index: Int, delta: Int): List<T> {
    val target = index + delta
    if (target !in indices) return this
    return toMutableList().apply { add(target, removeAt(index)) }
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun ChipRow(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    FlowRowCompat {
        labels.forEachIndexed { index, label -> GreenChip(label, index == selected) { onSelect(index) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowCompat(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun Toggle(label: String, checked: Boolean, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, { toggle() })
    }
}
