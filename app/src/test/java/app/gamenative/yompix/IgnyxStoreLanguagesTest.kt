package app.gamenative.yompix

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IgnyxStoreLanguagesTest {
    @Test
    fun steamListKeepsVoiceMarks() {
        val l = IgnyxStoreLanguages.fromSteam(
            "English<strong>*</strong>, Russian, Spanish - Latin America<br><strong>*</strong>languages with full audio support",
        )
        assertEquals(listOf("english", "russian", "latam"), l.map { it.steam })
        assertEquals(listOf(true, false, false), l.map { it.voice })
        assertEquals("latam", IgnyxStoreLanguages.mine(l, "spanish")?.steam)
        assertNull(IgnyxStoreLanguages.mine(l, "ukrainian"))
        assertEquals(emptyList<StoreLanguage>(), IgnyxStoreLanguages.fromSteam(""))
    }

    @Test
    fun gogScopesAreJoined() {
        fun e(code: String, name: String, type: String) =
            """{"_embedded":{"language":{"code":"$code","name":"$name"},"localizationScope":{"type":"$type"}}}"""
        val json = JSONObject(
            """{"_embedded":{"localizations":[${e("en-US", "English", "text")},${e("en-US", "English", "audio")},${e("ru-RU", "русский", "text")}]}}""",
        )
        val l = IgnyxStoreLanguages.fromGog(json)
        assertEquals(listOf("english" to true, "russian" to false), l.map { it.steam to it.voice })
    }
}
