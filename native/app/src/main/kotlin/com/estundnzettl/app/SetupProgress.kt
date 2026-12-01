package com.estundnzettl.app

/** Stable IDs are persisted; enum order is the order of the guided setup. */
enum class SetupChapter(val id: String) {
    PROFILE("profile"), WEEK("week"), RULES("rules"), CODES("codes"),
    PDF("pdf"), BACKUP("backup"), OTHER("other");
}

data class SetupProgress(
    val chapter: SetupChapter = SetupChapter.PROFILE,
    val reviewed: Set<SetupChapter> = emptySet(),
) {
    val finished get() = reviewed.size == SetupChapter.entries.size

    /** Skip moves on without marking a chapter or applying values. At the end,
     * store the first still-open chapter for the next (explicit) visit. */
    fun advance(confirm: Boolean): Pair<SetupProgress, Boolean> {
        val done = if (confirm) reviewed + chapter else reviewed - chapter
        val next = SetupChapter.entries.drop(chapter.ordinal + 1).firstOrNull { it !in done }
        val resume = next ?: SetupChapter.entries.firstOrNull { it !in done } ?: chapter
        return SetupProgress(resume, done) to (next == null)
    }

    fun encode() = chapter.id + ":" + reviewed.joinToString(",") { it.id }

    companion object {
        const val KEY = "pro_setup_progress_v1"
        fun decode(raw: String?): SetupProgress? {
            if (raw == null) return null
            val chapter = SetupChapter.entries.find { it.id == raw.substringBefore(':') } ?: return null
            val done = raw.substringAfter(':', "").split(',').toSet()
            return SetupProgress(chapter, SetupChapter.entries.filter { it.id in done }.toSet())
        }
    }
}
