package com.kaaldhwani.antar.bench

import com.kaaldhwani.antar.engine.ChatMessage

/**
 * The two texts whose words the full test gives to the model one after another: Antar's own, a little of everything
 * that is asked of it. Never change them without need: old results could no longer be compared with new ones.
 */
object FullTexts {
    val pot: List<ChatMessage> = turns(
        "Why does a clay pot keep water cool in summer?",
        "A clay pot is full of tiny holes. A little water seeps through the wall and dries on the outside. " +
            "Drying takes heat, and the pot takes that heat from the water inside, so the water gets cooler than the " +
            "air around it. This works best on dry, windy days. In humid weather the outside stays wet, hardly " +
            "anything dries, and the pot helps much less. A glazed pot doesn't work at all, because the glaze closes " +
            "the holes.",
        "और सर्दियों में क्या होता है? दो वाक्य लिखो।",
        "सर्दियों में हवा ठंडी होती है, इसलिए पानी बहुत धीरे सूखता है। घड़े का पानी तब कमरे की हवा जितना ही ठंडा रहता है।",
        "Write a Python function that says how many hours the water takes to cool, if it loses the same share of the " +
            "difference every hour.",
        "```python\ndef hours_to_cool(start, room, goal, share):\n" +
            "    if not room < goal < start:\n" +
            "        raise ValueError(\"goal must lie between room and start\")\n" +
            "    hours = 0\n" +
            "    while start > goal:\n" +
            "        start -= (start - room) * share\n" +
            "        hours += 1\n" +
            "    return hours\n```\n" +
            "With `hours_to_cool(34, 20, 25, 0.25)` the difference shrinks from 14 degrees to 10.5, 7.9, 5.9 and " +
            "4.4, so the answer is 4 hours.",
        "A pot holds 12 litres and loses 3 percent a day by drying. How much is left after two days?",
        "After one day 97 percent is left: 12 × 0.97 = 11.64 litres. After the second day it is 11.64 × 0.97 = 11.29 " +
            "litres. So about 0.7 litres have dried away."
    )

    val roof: List<ChatMessage> = turns(
        "Plan a small evening concert on a rooftop for 40 people.",
        "**Before the day**\n" +
            "1. Ask the owner in writing, and check how many people the roof may carry.\n" +
            "2. Tell the neighbours when the music ends.\n" +
            "3. Borrow 40 cushions and ten mats instead of chairs.\n\n" +
            "**On the day**\n" +
            "- 4 pm: carry everything up while it is light.\n" +
            "- 5 pm: sound check, with the speakers turned away from the street.\n" +
            "- 6:30 pm: doors open, water and tea by the stairs.\n" +
            "- 7 pm to 8:30 pm: music, with one break of ten minutes.\n\n" +
            "Keep one person at the stairs all evening, and a torch in every bag.",
        "Bhai, agar baarish ho gayi to?",
        "Tension mat lo, pehle se ek plan rakho. Neeche wala hall usi shaam ke liye book kar lo, aur subah 11 baje " +
            "mausam dekh kar faisla karo. Sabko ek hi message bhejo: \"Aaj ka program hall mein hoga, time wahi hai.\"",
        "Make a table of the costs.",
        "| Item | Number | Price | Sum |\n|---|---|---|---|\n| Cushions | 40 | 15 | 600 |\n| Mats | 10 | 50 | 500 |\n" +
            "| Tea and water | 40 | 20 | 800 |\n| Speakers | 1 | 2500 | 2500 |\n| **Total** | | | **4400** |",
        "And a query that lists everyone who hasn't paid.",
        "```sql\nSELECT g.name, g.phone\nFROM guests AS g\nLEFT JOIN payments AS p ON p.guest_id = g.id\n" +
            "WHERE p.id IS NULL\nORDER BY g.name;\n```\n" +
            "The left join keeps every guest, and guests without a payment have nothing on the right side."
    )

    private fun turns(vararg said: String) = said.mapIndexed { i, text -> ChatMessage(i % 2 == 0, text) }
}
