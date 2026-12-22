package com.aka.clipper

/** Asks Gemini for short timed caption chunks of one clip's audio. */
object GeminiCaptions {

    private const val PROMPT =
        "Transcribe this audio for video captions. The speech may be Hindi, English or a mix. " +
        "Write Hindi words in Devanagari script and English words in English. Do not translate. " +
        "Return ONLY a JSON array. Each item: {\"s\": start time in seconds (number), " +
        "\"e\": end time in seconds (number), \"t\": text of 2 to 3 words}. " +
        "Items must be in order, must not overlap, and times are relative to the start of this audio."

    fun transcribe(apiKey: String, model: String, wav: ByteArray, onStatus: (String) -> Unit = {}): List<Caption> {
        val arr = GeminiClient.askAboutAudio(apiKey, model, PROMPT, wav, onStatus)
        val list = ArrayList<Caption>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val s = GeminiClient.toSeconds(o.opt("s"))
            val e = GeminiClient.toSeconds(o.opt("e"))
            val t = o.optString("t", "").trim()
            if (s >= 0 && e > s && t.isNotEmpty()) list.add(Caption(s, e, t))
        }
        return list.sortedBy { it.start }
    }
}
