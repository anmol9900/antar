package com.kaaldhwani.antar.bench

/** What the tests ask. Never change them without need: old results could no longer be compared with new ones. */
object Prompts {
    const val EXPLAIN =
        "Explain in about 120 words how a sitar makes its sound, from the plucked string to the listener's ear."

    /** Here the next word is easy to guess, as when a text is edited or quoted. */
    const val COPY =
        "Copy this text exactly, word for word, and write nothing else. \"The lamp on the shore road was repaired on " +
            "Tuesday by two men from the council. They replaced the glass, cleaned the brass ring and painted the " +
            "post dark green, as it had been before the storm. A boy who watched them asked why the lamp was never " +
            "lit in winter. The older man pointed at the lake, where some three hundred geese were asleep, and said " +
            "that they had come a long way and wanted the dark. The boy thought about this. Then he asked whether " +
            "the geese knew who had switched off the light. The man said that they probably did not, and that this " +
            "was quite all right.\""

    /** Read before [EXPLAIN] when it is about how fast the model reads. */
    const val NOTES =
        "Read these notes first. The sitar is a long-necked lute of North Indian music. Its body is " +
            "usually a dried gourd, closed with a thin wooden plate called the tabli. The hollow neck, the " +
            "dandi, is made of toon or teak and carries about twenty curved metal frets, tied on with thread " +
            "so that the player can move them to suit a raga. Six or seven strings run over the frets. One " +
            "or two carry the melody; the others, the chikari, are struck for rhythm and to keep the home " +
            "note in the ear. Under the frets lie eleven to thirteen thinner strings, the tarab, which are " +
            "tuned to the notes of the raga and are seldom touched: they sound by themselves when a matching " +
            "note is played above them. All strings cross a flat, gently sloping bridge, the jawari, once " +
            "made of ivory or bone. Because the string grazes this slope as it swings, its point of contact " +
            "keeps shifting, and the high overtones come and go in a slow buzz that lasts as long as the " +
            "note. The player plucks with a wire pick, the mizrab, worn on the index finger, and pulls the " +
            "string sideways along a fret to bend a note by as much as five steps. This pull, the meend, " +
            "lets one stroke carry a whole phrase. A second, smaller gourd is sometimes fixed near the top " +
            "of the neck. "
}
