package app.gamenative.ui.component.dialog.state

import androidx.compose.runtime.saveable.mapSaver

data class GameFeedbackDialogState(
    val visible: Boolean,
    val appId: String = "",
    val rating: Int = 0, // 0-5 stars, 0 means no selection
    val selectedTags: Set<String> = emptySet(),
    val feedbackText: String = "",
    val confirmBtnText: String = "Submit",
    val dismissBtnText: String = "Close",
) {
    companion object {
        // Available tags for game issues
        val AVAILABLE_TAGS = listOf(
            "stutter",
            "crash",
            "graphics_issue",
            "audio_issue",
            "controls_issue",
            "slow_start",
            "battery_saver",
        )

        val Saver = mapSaver(
            save = { state ->
                mapOf(
                    "visible" to state.visible,
                    "appId" to state.appId,
                    "rating" to state.rating,
                    "selectedTags" to state.selectedTags.toList(),
                    "feedbackText" to state.feedbackText,
                    "confirmBtnText" to state.confirmBtnText,
                    "dismissBtnText" to state.dismissBtnText,
                )
            },
            restore = { savedMap ->
                GameFeedbackDialogState(
                    visible = savedMap["visible"] as Boolean,
                    appId = savedMap["appId"] as String,
                    rating = savedMap["rating"] as Int,
                    selectedTags = (savedMap["selectedTags"] as List<String>).toSet(),
                    feedbackText = savedMap["feedbackText"] as String,
                    confirmBtnText = savedMap["confirmBtnText"] as String,
                    dismissBtnText = savedMap["dismissBtnText"] as String,
                )
            },
        )
    }
}
