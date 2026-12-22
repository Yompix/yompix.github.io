package app.gamenative.yompix

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gamenative.R
import app.gamenative.ui.theme.PluviaTheme
import app.gamenative.utils.SteamUtils
import java.util.Locale
import org.json.JSONObject

/**
 * Ignyx Play: a language the store lists for a game. [steam] is Steam's name for it ("russian", also for
 * GOG games), [name] the store's English name, [voice] true when the store marks it as voiced.
 */
data class StoreLanguage(val steam: String, val name: String, val voice: Boolean)

/** The languages of a game as its own store lists them, and the card on the game's page that shows them. */
object IgnyxStoreLanguages {
    /** Steam's `supported_languages` in English: "English<strong>*</strong>, Russian<br><strong>*</strong>languages with full audio support". */
    fun fromSteam(html: String?): List<StoreLanguage> {
        if (html.isNullOrBlank()) return emptyList()
        return html.replace(Regex("(?is)<br\\s*/?>.*$"), "")
            .replace(Regex("<[^>]*>"), "")
            .split(',', '\n')
            .mapNotNull { part ->
                val name = part.replace("*", "").trim()
                IgnyxGameLanguage.storeNameToSteam(name)?.let { StoreLanguage(it, name, part.contains('*')) }
            }
            .distinctBy { it.steam }
    }

    /** GOG's v2 product: one `localizations` entry per language and scope ("text" or "audio"). */
    fun fromGog(game: JSONObject?): List<StoreLanguage> {
        val list = game?.optJSONObject("_embedded")?.optJSONArray("localizations") ?: return emptyList()
        val found = LinkedHashMap<String, StoreLanguage>()
        for (i in 0 until list.length()) {
            val entry = list.optJSONObject(i)?.optJSONObject("_embedded") ?: continue
            val language = entry.optJSONObject("language") ?: continue
            val code = language.optString("code")
            if (code.isBlank()) continue
            val locale = Locale.forLanguageTag(if (code == "cn") "zh-Hans" else code)
            val steam = SteamUtils.steamLanguageForAppLocale(locale)
            val name = language.optString("name").ifBlank { locale.getDisplayLanguage(Locale.ENGLISH) }
            val voice = entry.optJSONObject("localizationScope")?.optString("type") == "audio"
            val before = found[steam]
            found[steam] = before?.copy(voice = before.voice || voice) ?: StoreLanguage(steam, name, voice)
        }
        return found.values.toList()
    }

    /** The entry for the player's language; Spanish and Portuguese also count in their other variant. */
    fun mine(languages: List<StoreLanguage>, wanted: String): StoreLanguage? {
        val sibling = when (wanted) {
            "spanish" -> "latam"
            "latam" -> "spanish"
            "portuguese" -> "brazilian"
            "brazilian" -> "portuguese"
            else -> null
        }
        return languages.firstOrNull { it.steam == wanted } ?: languages.firstOrNull { it.steam == sibling }
    }

    @Composable
    fun Card(languages: List<StoreLanguage>, modifier: Modifier = Modifier) {
        if (languages.isEmpty()) return
        val locale = LocalContext.current.resources.configuration.locales[0]
        val wanted = remember(locale) { SteamUtils.steamLanguageForAppLocale(locale) }
        val own = remember(languages, wanted) { mine(languages, wanted) }
        val anyVoice = remember(languages) { languages.any { it.voice } }
        fun shown(steam: String, name: String) = IgnyxGameLanguage.displayName(steam, locale) ?: name
        val myName = own?.let { shown(it.steam, it.name) }
            ?: shown(wanted, locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) })
        val all = remember(languages, locale) { languages.joinToString { shown(it.steam, it.name) } }
        val voiced = remember(languages, locale) { languages.filter { it.voice }.joinToString { shown(it.steam, it.name) } }
        var open by remember(languages) { mutableStateOf(false) }
        val shape = RoundedCornerShape(12.dp)
        Surface(
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            modifier = modifier.fillMaxWidth().clip(shape).clickable { open = !open },
        ) {
            Column(modifier = Modifier.padding(14.dp).animateContentSize()) {
                Text(
                    text = stringResource(R.string.ignyx_store_languages_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = when {
                        own == null -> "✕ " + stringResource(R.string.ignyx_store_languages_none, myName)
                        own.voice -> "✓ " + stringResource(R.string.ignyx_store_languages_voice, myName)
                        // Without a single voiced mark the store simply doesn't say.
                        anyVoice -> "✓ " + stringResource(R.string.ignyx_store_languages_text_only, myName)
                        else -> "✓ " + stringResource(R.string.ignyx_store_languages_text, myName)
                    },
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (own != null) PluviaTheme.colors.statusInstalled else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Text(
                    text = stringResource(R.string.ignyx_store_languages_all_text, all),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (open) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
                if (anyVoice) {
                    Text(
                        text = stringResource(R.string.ignyx_store_languages_all_voice, voiced),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (open) Int.MAX_VALUE else 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}
