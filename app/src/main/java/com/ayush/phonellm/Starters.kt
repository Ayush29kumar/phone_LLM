package com.ayush.phonellm

/** Ready-made ideas, from the Nothing Playground and Claude widget examples. */
data class Starter(val label: String, val prompt: String)

object Starters {
    val all = listOf(
        Starter("Next meeting", "A widget showing my next calendar event today with its time and place, or 'Nothing next' if there is none"),
        Starter("Countdown", "A countdown to January 14 with days left, and a checklist: QA, pricing page, press kit"),
        Starter("Scoreboard", "A retro scoreboard to track my pickleball wins and losses"),
        Starter("Battery", "A big battery level display that says if the phone is charging"),
        Starter("Water", "A water tracker: tap a glass to add 250 ml, show today's total toward 2 litres, reset at midnight"),
        Starter("Ask AI", "A box where I type a question and the on-device AI answers it"),
    )
}
