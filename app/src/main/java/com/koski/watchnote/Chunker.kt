package com.koski.watchnote

/** Cuts a long text into pieces that each fit the watch's notification limit. */
object Chunker {

    fun split(text: String, bodyLimit: Int): List<String> {
        require(bodyLimit >= 8) { "bodyLimit must be at least 8" }

        val paragraphs = text.trim().replace("\r\n", "\n").split('\n')
            .map { it.trim() }
            .flatMap { paragraph ->
                if (lengthInChars(paragraph) <= bodyLimit) listOf(paragraph) else splitByWords(paragraph, bodyLimit)
            }

        val chunks = mutableListOf<String>()
        var current = ""
        for (paragraph in paragraphs) {
            val merged = if (current.isEmpty()) paragraph else "$current\n$paragraph"
            if (lengthInChars(merged) <= bodyLimit) {
                current = merged
            } else {
                if (current.isNotEmpty()) chunks += current
                current = paragraph
            }
        }
        if (current.isNotEmpty()) chunks += current
        return chunks
    }

    private fun splitByWords(paragraph: String, bodyLimit: Int): List<String> {
        val pieces = mutableListOf<String>()
        var current = ""
        for (word in paragraph.split(' ').filter { it.isNotEmpty() }) {
            if (lengthInChars(word) > bodyLimit) {
                if (current.isNotEmpty()) {
                    pieces += current
                    current = ""
                }
                pieces += cutByCharacters(word, bodyLimit)
                continue
            }
            val merged = if (current.isEmpty()) word else "$current $word"
            if (lengthInChars(merged) <= bodyLimit) {
                current = merged
            } else {
                pieces += current
                current = word
            }
        }
        if (current.isNotEmpty()) pieces += current
        return pieces
    }

    private fun cutByCharacters(word: String, bodyLimit: Int): List<String> =
        word.codePoints().toArray().toList().chunked(bodyLimit) { codes ->
            String(codes.toIntArray(), 0, codes.size)
        }

    private fun lengthInChars(text: String): Int = text.codePointCount(0, text.length)
}
