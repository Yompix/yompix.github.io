package app.gamenative.mods

import app.gamenative.data.ModTargetRoot
import java.util.Locale

/** What a mod mostly is, in words a player understands. */
enum class ModContentKind { TEXT, VOICE, VIDEO, TEXTURES, OTHER }

/**
 * Short, plain description of a mod before it is applied: what it contains and how many of
 * the game's files it replaces. Pure logic, no Android, so it is cheap to compute.
 */
data class ModPlainSummary(
    val kinds: List<ModContentKind>,
    val replacedFiles: Int,
    val addedFiles: Int,
    val unplacedFiles: Int,
    val installerOnly: Boolean,
) {
    val hasPlacement: Boolean get() = replacedFiles + addedFiles > 0

    companion object {
        private val voiceExtensions = setOf(
            "wav", "ogg", "mp3", "wma", "flac", "opus", "xwb", "xsb", "xgs", "bnk", "fsb", "wem", "pck",
            "uax", "awc", "snd", "xma", "aud", "spk",
        )
        private val voiceFolders = setOf(
            "sound", "sounds", "audio", "speech", "voice", "voices", "vo", "dialog", "dialogue", "sfx", "music",
        )
        private val textExtensions = setOf(
            "int", "rus", "ukr", "loc", "locres", "lng", "lang", "str", "po", "mo", "csv", "ttf", "otf", "fnt",
            "dict", "lan", "gxt", "tab",
        )
        private val textFolders = setOf(
            "localization", "localisation", "localized", "locale", "locales", "lang", "language", "languages",
            "text", "texts", "strings", "l10n", "i18n", "fonts", "font", "subtitles", "russian", "rus",
        )
        private val videoExtensions = setOf("bik", "bk2", "usm", "webm", "wmv", "mp4", "avi", "ogv", "mkv", "sfd")
        private val textureExtensions = setOf("dds", "tga", "png", "jpg", "jpeg", "bmp", "utx", "tfc", "ytd", "xpr", "tex")
        private val installerExtensions = setOf("exe", "msi")

        fun from(plan: ModInstallPlan, index: ModArchiveIndex, game: GameFileSnapshot): ModPlainSummary {
            val installable = index.files.filter { it.role.participatesInAutomaticPlacement() }
            val installerOnly = installable.isNotEmpty() && installable.all { file ->
                file.normalizedKey.substringAfterLast('.', "") in installerExtensions
            }
            val placed = plan.files.filter { it.status == PlannedFileStatus.PLACED }
            var replaced = 0
            placed.forEach { file ->
                val inGameDir = file.targetRoot == null || file.targetRoot == ModTargetRoot.GAME_DIR.name
                val target = file.targetRelativePath?.replace('\\', '/')?.lowercase(Locale.ROOT)
                if (inGameDir && target != null && target in game.files) replaced++
            }
            val counts = HashMap<ModContentKind, Int>()
            placed.forEach { file ->
                val path = (file.targetRelativePath ?: file.sourceRelativePath).replace('\\', '/').lowercase(Locale.ROOT)
                val kind = kindOf(path)
                counts[kind] = counts.getOrDefault(kind, 0) + 1
            }
            val total = placed.size.coerceAtLeast(1)
            // Keep a kind when it is a real part of the mod, not one stray file.
            val kinds = counts.entries
                .filter { (kind, count) -> kind != ModContentKind.OTHER && (count * 20 >= total || count >= 5) }
                .sortedBy { it.key.ordinal }
                .map { it.key }
                .ifEmpty { if (placed.isEmpty()) emptyList() else listOf(ModContentKind.OTHER) }
            val unplaced = plan.files.count {
                it.status == PlannedFileStatus.UNSUPPORTED ||
                    it.status == PlannedFileStatus.MISSING ||
                    it.status == PlannedFileStatus.CONFLICTED
            }
            return ModPlainSummary(
                kinds = kinds,
                replacedFiles = replaced,
                addedFiles = placed.size - replaced,
                unplacedFiles = unplaced,
                installerOnly = installerOnly,
            )
        }

        internal fun kindOf(path: String): ModContentKind {
            val extension = path.substringAfterLast('.', "").substringAfterLast('/')
            val folders = path.split('/').dropLast(1)
            return when {
                extension in videoExtensions -> ModContentKind.VIDEO
                extension in voiceExtensions -> ModContentKind.VOICE
                extension in textExtensions -> ModContentKind.TEXT
                extension in textureExtensions -> ModContentKind.TEXTURES
                folders.any { it in textFolders } -> ModContentKind.TEXT
                folders.any { it in voiceFolders } -> ModContentKind.VOICE
                else -> ModContentKind.OTHER
            }
        }
    }
}
