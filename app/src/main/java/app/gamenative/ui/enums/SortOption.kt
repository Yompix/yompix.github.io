package app.gamenative.ui.enums

import androidx.annotation.StringRes
import app.gamenative.R

/**
 * Sort options for the library list. Icon mapping is handled separately in the UI layer
 */
enum class SortOption(
    @param:StringRes val displayTextRes: Int,
    val key: String,
) {
    INSTALLED_FIRST(displayTextRes = R.string.sort_installed_first, key = "installed_first"),
    NAME_ASC(displayTextRes = R.string.sort_name_asc, key = "name_asc"),
    NAME_DESC(displayTextRes = R.string.sort_name_desc, key = "name_desc"),
    RECENTLY_PLAYED(displayTextRes = R.string.sort_recently_played, key = "recently_played"),
    SIZE_SMALLEST(displayTextRes = R.string.sort_size_smallest, key = "size_smallest"),
    SIZE_LARGEST(displayTextRes = R.string.sort_size_largest, key = "size_largest"),
    FPS_HIGH(displayTextRes = R.string.sort_fps, key = "fps_high"),
    RUNS_HIGH(displayTextRes = R.string.sort_runs, key = "runs_high"),
    REVIEWS_HIGH(displayTextRes = R.string.sort_reviews, key = "reviews_high"),
    REVIEWS_GPU_HIGH(displayTextRes = R.string.sort_reviews_gpu, key = "reviews_gpu_high"),
    COMPATIBILITY(displayTextRes = R.string.sort_compatibility, key = "compatibility"),
    ;

    /** Sorts built on GameNative's server stats; Ignyx Play has no such server, so they are hidden. */
    fun ignyxNeedsServer(): Boolean =
        this == FPS_HIGH || this == RUNS_HIGH || this == REVIEWS_HIGH || this == REVIEWS_GPU_HIGH || this == COMPATIBILITY

    companion object {
        fun fromKey(key: String): SortOption {
            val found = entries.find { it.key == key } ?: INSTALLED_FIRST
            return if (!app.gamenative.BuildConfig.SHARE_DATA && found.ignyxNeedsServer()) INSTALLED_FIRST else found
        }

        @Deprecated("Use fromKey for stable persistence", replaceWith = ReplaceWith("fromKey(key)"))
        fun fromOrdinal(ordinal: Int): SortOption {
            return entries.getOrElse(ordinal) { INSTALLED_FIRST }
        }

        fun next(current: SortOption): SortOption {
            val nextIndex = (current.ordinal + 1) % entries.size
            return entries[nextIndex]
        }

        fun previous(current: SortOption): SortOption {
            val prevIndex = if (current.ordinal == 0) entries.size - 1 else current.ordinal - 1
            return entries[prevIndex]
        }
    }
}
