package app.gamenative.mods

import java.io.File
import java.nio.file.Files
import java.util.Locale

/**
 * Snapshot of the installed game's own files, used to work out where the files of a
 * player-supplied mod (translation, voice-over, texture pack...) belong.
 *
 * Keys are lower-case relative paths with '/' separators; values keep the real case.
 */
class GameFileSnapshot(
    val files: Map<String, String> = emptyMap(),
    val truncated: Boolean = false,
) {
    override fun toString(): String = "GameFileSnapshot(files=${files.size}, truncated=$truncated)"

    val isEmpty: Boolean get() = files.isEmpty()

    /** Lower-case directory path -> real-case directory path, for every ancestor of a game file. */
    val directories: Map<String, String> by lazy {
        val dirs = HashMap<String, String>()
        // Walk the real-case path and lower-case each folder on its own, so a name whose
        // lower-case form has another length can never shift the cut.
        files.values.forEach { real ->
            var index = real.lastIndexOf('/')
            while (index > 0) {
                val dirReal = real.substring(0, index)
                val dirLower = dirReal.lowercase(Locale.ROOT)
                if (dirs.containsKey(dirLower)) break
                dirs[dirLower] = dirReal
                index = dirReal.lastIndexOf('/')
            }
        }
        dirs
    }

    /** File name -> its only path in the game, or null when the name appears more than once. */
    val uniqueByName: Map<String, String?> by lazy {
        val names = HashMap<String, String?>()
        files.keys.forEach { lower ->
            val name = lower.substringAfterLast('/')
            names[name] = if (names.containsKey(name)) null else lower
        }
        names
    }

    companion object {
        const val MAX_FILES = 200_000
        private const val MAX_DIRECTORIES = 50_000
        private const val MAX_DEPTH = 16
        private const val MAX_PATH_LENGTH = ModImportSafetyLimits.MAX_RELATIVE_PATH_LENGTH

        /**
         * Lists the game's files without following links and with hard limits, so a huge or
         * looping install cannot stall the phone. Read-only: nothing in the game is touched.
         */
        fun scan(root: File?): GameFileSnapshot {
            if (root == null || !root.isDirectory) return GameFileSnapshot()
            val result = HashMap<String, String>()
            var truncated = false
            var visitedDirectories = 0
            val stack = ArrayDeque<Pair<File, String>>()
            stack.addLast(root to "")
            while (stack.isNotEmpty()) {
                val (dir, prefix) = stack.removeLast()
                if (++visitedDirectories > MAX_DIRECTORIES) {
                    truncated = true
                    break
                }
                val depth = if (prefix.isEmpty()) 0 else prefix.count { it == '/' } + 1
                val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
                for (child in children) {
                    if (result.size >= MAX_FILES) {
                        truncated = true
                        break
                    }
                    val isLink = runCatching { Files.isSymbolicLink(child.toPath()) }.getOrDefault(true)
                    if (isLink) continue
                    val relative = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                    if (relative.length > MAX_PATH_LENGTH) continue
                    if (child.isDirectory) {
                        if (depth + 1 < MAX_DEPTH) stack.addLast(child to relative) else truncated = true
                    } else if (child.isFile) {
                        result[relative.lowercase(Locale.ROOT)] = relative
                    }
                }
                if (truncated && result.size >= MAX_FILES) break
            }
            return GameFileSnapshot(result, truncated)
        }
    }
}

/**
 * Works out where each file of a mod archive goes by comparing it with the game's own layout:
 * strips wrapper folders ("MyTranslation v2/ContentBaked/..."), keeps folders the game already
 * has, and places loose files whose name exists exactly once in the game. Files that match
 * nothing are left unplaced, so they are never dumped into the game folder at random.
 */
internal object GameFileMatchPlanner {
    data class Result(
        val drafts: List<ModPlacementPresetDraft>,
        val placedFiles: Int,
        val replacedFiles: Int,
        val strippedWrappers: List<String>,
        /** Archive display path -> where that file goes in the game (real case, '/' separators). */
        val targets: Map<String, String> = emptyMap(),
    )

    private const val MAX_ROUNDS = 8
    private val genericStems = setOf("data", "readme", "config", "settings", "default", "image", "icon", "sound", "music", "font", "index", "main", "file", "test")
    private const val EXACT_SCORE = 3
    private const val FOLDER_SCORE = 1
    private val neverMatchedExtensions = setOf("exe", "msi", "bat", "cmd", "com", "ps1", "vbs", "scr")

    fun plan(index: ModArchiveIndex, game: GameFileSnapshot): Result? {
        if (game.isEmpty || index.hasFomod) return null
        // Programs and scripts are never matched: an installer is never run or copied, and a
        // replaced game program is not something to do without the player choosing it.
        val candidates = index.files.filter { file ->
            file.normalizedKey.isNotBlank() &&
                file.role.participatesInAutomaticPlacement() &&
                file.normalizedKey.substringAfterLast('.', "") !in neverMatchedExtensions
        }
        if (candidates.isEmpty()) return null
        val gameFiles = game.files
        val gameDirs = game.directories
        val topDirs = gameDirs.keys.filterTo(HashSet()) { '/' !in it }

        val remaining = candidates.toMutableList()
        val targets = LinkedHashMap<IndexedArchiveFile, String>()
        val drafts = mutableListOf<ModPlacementPresetDraft>()
        val stripped = mutableListOf<String>()

        var rounds = 0
        while (rounds < MAX_ROUNDS && remaining.isNotEmpty()) {
            rounds++
            val scores = HashMap<String, Int>()
            remaining.forEach { file ->
                val key = file.normalizedKey
                var start = 0
                while (true) {
                    val relative = if (start == 0) key else key.substring(start)
                    val slash = relative.lastIndexOf('/')
                    val points = when {
                        relative in gameFiles -> EXACT_SCORE
                        slash > 0 && relative.substring(0, slash) in gameDirs -> FOLDER_SCORE
                        else -> 0
                    }
                    if (points > 0) {
                        val prefix = if (start == 0) "" else key.substring(0, start - 1)
                        scores[prefix] = scores.getOrDefault(prefix, 0) + points
                    }
                    val next = key.indexOf('/', start)
                    if (next < 0) break
                    start = next + 1
                }
            }
            val best = scores.entries.maxWithOrNull(
                compareBy<Map.Entry<String, Int>> { it.value }
                    .thenByDescending { entry -> if (entry.key.isEmpty()) 0 else entry.key.count { it == '/' } + 1 },
            ) ?: break
            val prefix = best.key
            val skip = if (prefix.isEmpty()) 0 else prefix.count { it == '/' } + 1
            val placedThisRound = mutableListOf<IndexedArchiveFile>()
            remaining.forEach { file ->
                val key = file.normalizedKey
                val relative = when {
                    prefix.isEmpty() -> key
                    key.startsWith("$prefix/") -> key.substring(prefix.length + 1)
                    else -> return@forEach
                }
                val parent = relative.substringBeforeLast('/', "")
                val fits = relative in gameFiles ||
                    (parent.isNotEmpty() && parent in gameDirs) ||
                    (parent.isNotEmpty() && relative.substringBefore('/') in topDirs)
                if (!fits) return@forEach
                val displaySegments = file.displayPath.split('/')
                val displayRelative = if (displaySegments.size == key.count { it == '/' } + 1) {
                    displaySegments.subList(skip, displaySegments.size).joinToString("/")
                } else {
                    relative
                }
                targets[file] = realCase(relative, displayRelative, game)
                placedThisRound += file
            }
            // Cannot happen (the best prefix always has a fitting file), but never loop on nothing.
            if (placedThisRound.isEmpty()) break
            val placedSet = placedThisRound.toHashSet()
            remaining.removeAll(placedSet)
            val sourceDisplay = placedThisRound.first().displayPath.split('/').take(skip).joinToString("/")
            if (prefix.isNotEmpty()) stripped += sourceDisplay
            // One folder rule only when every archive file under it (docs and programs included)
            // is placed as-is; otherwise exact per-file rules, so nothing extra is copied.
            val underPrefix = if (prefix.isEmpty()) index.files else index.filesUnder(prefix)
            val wholeFolder = underPrefix.isNotEmpty() && underPrefix.all { it in placedSet }
            if (wholeFolder) {
                drafts += ModPlacementPresetDraft(sourceSubpath = sourceDisplay, targetRelativePath = "")
            } else {
                drafts += fileDrafts(placedThisRound, targets)
            }
        }

        // Loose files whose name exists exactly once in the game (e.g. a flat archive of .int files).
        // Only trusted after a full scan: a cut-short list cannot prove a name is unique.
        val usedTargets = targets.values.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
        val looseMatches = mutableListOf<IndexedArchiveFile>()
        if (!game.truncated) remaining.forEach { file ->
            val name = file.normalizedKey.substringAfterLast('/')
            // Generic names ("1.png", "data.bin") prove nothing, so only distinctive ones match.
            val stem = name.substringBeforeLast('.')
            if (stem.length < 4 || stem.all { it.isDigit() } || stem in genericStems) return@forEach
            val unique = game.uniqueByName[name] ?: return@forEach
            if (unique in usedTargets) return@forEach
            targets[file] = gameFiles[unique] ?: unique
            usedTargets += unique
            looseMatches += file
        }
        if (looseMatches.isNotEmpty()) drafts += fileDrafts(looseMatches, targets)
        if (targets.isEmpty()) return null
        val replaced = targets.values.count { it.lowercase(Locale.ROOT) in gameFiles }
        return Result(
            drafts,
            targets.size,
            replaced,
            stripped.distinct(),
            targets.entries.associate { (file, target) -> file.displayPath to target },
        )
    }

    /** Groups files by destination folder; a file source keeps its own name inside that folder. */
    private fun fileDrafts(
        files: List<IndexedArchiveFile>,
        targets: Map<IndexedArchiveFile, String>,
    ): List<ModPlacementPresetDraft> {
        val sameName = files.filter { file ->
            targets[file]?.substringAfterLast('/')?.equals(file.displayPath.substringAfterLast('/'), ignoreCase = true) == true
        }
        return sameName.groupBy { targets.getValue(it).substringBeforeLast('/', "") }
            .toSortedMap(String.CASE_INSENSITIVE_ORDER)
            .map { (folder, group) ->
                ModPlacementPresetDraft(
                    sourceSubpath = ModPlacementSources.encode(group.map { it.displayPath }),
                    targetRelativePath = folder,
                )
            }
    }

    /** Uses the game's own spelling for every folder that already exists. */
    private fun realCase(relativeLower: String, relativeDisplay: String, game: GameFileSnapshot): String {
        game.files[relativeLower]?.let { return it }
        val lowerSegments = relativeLower.split('/')
        val displaySegments = relativeDisplay.split('/').takeIf { it.size == lowerSegments.size } ?: lowerSegments
        var known = 0
        var knownReal = ""
        for (count in lowerSegments.size - 1 downTo 1) {
            val dir = lowerSegments.subList(0, count).joinToString("/")
            val real = game.directories[dir]
            if (real != null) {
                known = count
                knownReal = real
                break
            }
        }
        val rest = displaySegments.subList(known, displaySegments.size).joinToString("/")
        return if (knownReal.isEmpty()) rest else "$knownReal/$rest"
    }
}
