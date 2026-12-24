package com.controldmanager.app.widget

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * The Daily digest's words: plain rules, no AI. Each rule that applies adds a sentence with a weight, and the two that
 * matter most are shown. With nothing out of the ordinary it says so.
 */

internal class DigestEndpoint(val id: String, val name: String, val queries: Long, val usual: Long)

internal class DigestInput(
    val queries: Long, val blocked: Long,
    /** A usual day's queries and blocked share (0 to 1); null without enough earlier days to compare with. */
    val usual: Long?, val usualBlocked: Double?,
    val endpoints: List<DigestEndpoint>,
    /** Often blocked yesterday, and not among the domains blocked in the week before: name to count. */
    val newBlocked: List<Pair<String, Long>>,
    val topBlocked: Pair<String, Long>?,
)

/** [kind] is "endpoint" (opened by [id]) or "domain" (looked up in the activity log). */
internal class DigestHighlight(val kind: String, val id: String, val title: String, val detail: String)

internal class Digest(val mood: String, val headline: String, val lines: List<String>, val changePct: Int?, val highlights: List<DigestHighlight>)

private fun n(v: Long) = String.format(Locale.getDefault(), "%,d", v)

/** [variant] (the day's number) picks between phrasings, so it doesn't read the same every morning. */
internal fun writeDigest(d: DigestInput, variant: Int = 0): Digest {
    if (d.queries <= 0) return Digest(
        "No queries", "No queries yesterday.", listOf("Usage shows here for endpoints with Analytics on."), null, emptyList(),
    )
    fun say(vararg options: String) = options[Math.floorMod(variant, options.size)]
    val change = d.usual?.takeIf { it > 0 }?.let { ((d.queries.toDouble() / it - 1) * 100).roundToInt() }
    val mood = when {
        change == null -> "Yesterday"
        change <= -20 -> say("A quiet day", "A slow day")
        change >= 20 -> say("A busy day", "Busier than usual")
        else -> say("A normal day", "A day like most")
    }
    class Found(val weight: Double, val line: String, val highlight: DigestHighlight?)
    val found = mutableListOf<Found>()
    d.endpoints.forEach { e ->
        val times = e.queries.toDouble() / e.usual.coerceAtLeast(1)
        val detail = "${n(e.queries)} queries, usually ${n(e.usual)}"
        val spot = DigestHighlight("endpoint", e.id, e.name, detail)
        when {
            // Small endpoints jump around, so only ones that do something are worth a word.
            e.queries == 0L && e.usual >= 300 -> found += Found(3.0, say("${e.name} was silent all day.", "Not a single query from ${e.name}."), spot)
            e.queries >= 300 && e.usual >= 50 && times >= 1.8 -> found += Found(
                minOf(times, 5.0),
                "${e.name} made about ${if (times < 2.5) "twice" else "${times.roundToInt()} times"} as many queries as usual.", spot,
            )
        }
    }
    d.newBlocked.firstOrNull()?.let { (name, count) ->
        val more = d.newBlocked.size
        found += Found(
            1.5 + more / 10.0,
            if (more == 1) "$name got blocked a lot, and wasn't last week." else say("$more new domains got blocked, including $name.", "New among the blocked: $name and ${more - 1} more."),
            DigestHighlight("domain", name, name, "New, blocked ${n(count)} times"),
        )
    }
    val share = d.blocked.toDouble() / d.queries
    d.usualBlocked?.let { usual ->
        if (abs(share - usual) >= 0.05) found += Found(
            2.0, "Blocking went ${if (share > usual) "up" else "down"} to ${(share * 100).roundToInt()}%, from the usual ${(usual * 100).roundToInt()}%.", null,
        )
    }
    found.sortByDescending { it.weight }
    val top = d.topBlocked?.let { (name, count) -> DigestHighlight("domain", name, name, "Blocked most, ${n(count)} times") }
    val lines = when {
        found.isNotEmpty() -> found.take(2).map { it.line }
        d.usual == null -> listOfNotNull(top?.let { "${it.title} was blocked most." }, "After a few days this compares with your usual day.")
        else -> listOfNotNull(say("Nothing stood out.", "All as usual."), d.topBlocked?.let { "${it.first} was blocked most, ${n(it.second)} times." })
    }
    // The endpoints and domains behind the sentences come first, then the most blocked domain.
    val highlights = (found.mapNotNull { it.highlight } + listOfNotNull(top)).distinctBy { it.id }.take(2)
    return Digest(mood, "$mood: ${n(d.queries)} queries, ${n(d.blocked)} blocked.", lines, change, highlights)
}
