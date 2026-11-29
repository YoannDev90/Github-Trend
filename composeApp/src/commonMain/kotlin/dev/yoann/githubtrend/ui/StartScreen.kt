package dev.yoann.githubtrend.ui

/** Screen the app opens on. Anything but [Feed] is meant for scripted runs. */
enum class StartScreen {
    Feed,
    Settings,
    ThemeEditor,
    Log,
    ;

    companion object {
        /** Reads `--settings`, `--theme` and `--log`; unknown arguments are ignored. */
        fun fromArgs(args: List<String>): StartScreen = when {
            args.any { it.trimStart('-') == "log" } -> Log
            args.any { it.trimStart('-') == "theme" } -> ThemeEditor
            args.any { it.trimStart('-') == "settings" } -> Settings
            else -> Feed
        }
    }
}
