package com.kaaldhwani.antar

import com.kaaldhwani.antar.agent.Briefing
import com.kaaldhwani.antar.agent.Change
import com.kaaldhwani.antar.agent.Compaction
import com.kaaldhwani.antar.agent.Evidence
import com.kaaldhwani.antar.agent.Room
import com.kaaldhwani.antar.agent.Told
import com.kaaldhwani.antar.agent.ToolStep
import com.kaaldhwani.antar.engine.AnswerPart
import com.kaaldhwani.antar.engine.ChatFile
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.ReplyEnd
import com.kaaldhwani.antar.engine.Thoughts
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** One conversation. [contextStart] is the first message the model still sees; older ones stay on screen. */
data class Chat(
    val messages: List<ChatMessage> = emptyList(),
    val contextStart: Int = 0,
    val id: String = "",
    val updated: Long = 0,
    /** The GitHub project the model may look through here. */
    val project: String? = null,
    /** What the model knows of its tools, as told from message [toldFrom] on. */
    val told: Told? = null,
    val toldFrom: Int = 0,
    /** How long the model thinks here: a level's id, or null for not at all. */
    val thinking: String? = null,
    /** Tokens the engine counted here for each one that [Room] guessed, which is on the high side. At most 1. */
    val density: Double = 1.0,
    /** What the model noted of the messages before [contextStart], see [Compaction]. Empty: it knows nothing of them. */
    val notes: String = ""
) {
    val visibleToModel get() = messages.drop(contextStart)

    val title: String
        get() = messages.firstOrNull()?.let { m -> m.text.ifBlank { m.files.firstOrNull()?.name.orEmpty() } }
            .orEmpty().lineSequence().first().trim().take(TITLE_CHARS).ifEmpty { "Conversation" }

    /**
     * The conversation with what the model must be told before the newest question. What it has already read stays as
     * it is. Only when it has to read everything again anyway is it all put into the first words.
     */
    fun briefed(now: Told): Chat {
        val old = told?.takeIf { toldFrom == contextStart && it.level == now.level && it.model == now.model }
        if (old == null) {
            return copy(
                messages = messages.mapIndexed { i, m ->
                    if (i < contextStart) {
                        m
                    } else {
                        m.copy(
                            before = if (i == contextStart) Briefing.start(now) else emptyList(),
                            earlier = if (i == contextStart) notes else "",
                            steps = m.steps.map { it.copy(after = null) }
                        )
                    }
                },
                told = now,
                toldFrom = contextStart
            )
        }
        val (said, knows) = Briefing.change(old, now)
        val last = messages.last()
        return copy(
            messages = if (said == null) messages else messages.dropLast(1) + last.copy(before = last.before + said),
            told = knows
        )
    }

    /**
     * Drops the older half of what the model sees, starting from a question. Half, not one message at a time: each
     * change makes the model read the conversation again from the start. Null when nothing is left to drop.
     */
    fun forgetOlderHalf(): Chat? {
        val lastQuestion = messages.indexOfLast { it.fromUser }
        var start = contextStart + ((messages.size - contextStart) / 2).coerceAtLeast(1)
        while (start < messages.size && !messages[start].fromUser) start++
        start = start.coerceAtMost(lastQuestion)
        return if (start > contextStart) copy(contextStart = start) else null
    }

    private companion object {
        const val TITLE_CHARS = 80
    }
}

data class ChatSummary(val id: String, val title: String, val updated: Long)

/** Saved conversations, one file each. [old] is where the single conversation of version 0.2 was kept. */
class ChatStore(
    private val dir: File,
    private val old: File? = null,
    private val now: () -> Long = System::currentTimeMillis
) {
    /** Newest first. */
    fun list(): List<ChatSummary> =
        all().map { ChatSummary(it.id, it.title, it.updated) }.sortedByDescending { it.updated }

    fun latest(): Chat? = all().maxByOrNull { it.updated }

    fun load(id: String): Chat? = file(id)?.let(::read)

    /** Writes the conversation and returns it with its id and time. An empty one is not worth a file. */
    fun save(chat: Chat): Chat {
        if (chat.messages.isEmpty()) return chat
        val time = now()
        val saved = chat.copy(id = chat.id.ifEmpty { freeId(time) }, updated = time)
        dir.mkdirs()
        write(File(dir, "${saved.id}.json"), saved)
        return saved
    }

    fun delete(id: String) {
        file(id)?.delete()
    }

    private fun all(): List<Chat> {
        bringOldOne()
        return dir.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull(::read)
    }

    private fun bringOldOne() {
        if (old?.exists() != true) return
        val chat = read(old)
        if (chat != null) save(chat.copy(id = ""))
        old.delete()
    }

    private fun freeId(time: Long): String {
        var n = time
        while (File(dir, "$n.json").exists()) n++
        return "$n"
    }

    /** Ids are numbers; anything else can't name a file. */
    private fun file(id: String) = id.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.let { File(dir, "$it.json") }

    private fun read(f: File): Chat? = try {
        val o = JSONObject(f.readText())
        val list = o.getJSONArray("messages")
        Chat(
            List(list.length()) { i -> message(list.getJSONObject(i)) },
            o.getInt("start"),
            f.nameWithoutExtension,
            o.optLong("updated", f.lastModified()),
            if (o.has("project")) o.getString("project") else null,
            o.optJSONObject("told")?.let(::told),
            o.optInt("toldFrom"),
            text(o, "thinking"),
            o.optDouble("density", 1.0).takeIf { it in Room.DENSEST..1.0 } ?: 1.0,
            o.optString("notes")
        )
    } catch (_: Exception) {
        null
    }

    private fun told(o: JSONObject) = Told(
        o.getBoolean("internet"),
        if (o.has("project")) o.getString("project") else null,
        o.getString("day"),
        o.getBoolean("knowsInternet"),
        o.getBoolean("knowsCode"),
        o.optString("wishes"),
        text(o, "level"),
        text(o, "model") ?: Told.FIRST_MODEL
    )

    private fun text(o: JSONObject, key: String) = if (o.has(key)) o.getString(key) else null

    private fun thoughts(o: JSONObject): Thoughts? = o.optJSONObject("thoughts")?.let {
        Thoughts(
            it.getString("text"),
            it.getInt("tokens"),
            it.getDouble("seconds"),
            Thoughts.Ended.valueOf(it.getString("ended")),
            it.optBoolean("kept", true)
        )
    }

    private fun json(t: Thoughts): JSONObject = JSONObject().put("text", t.text).put("tokens", t.tokens)
        .put("seconds", t.seconds).put("ended", t.ended.name).put("kept", t.kept)

    private fun message(o: JSONObject): ChatMessage {
        val before = o.optJSONArray("before")
        val files = o.optJSONArray("files")
        val steps = o.optJSONArray("steps")
        return ChatMessage(
            o.getBoolean("user"),
            o.getString("text"),
            List(files?.length() ?: 0) { i ->
                files!!.getJSONObject(i).let { ChatFile(it.getString("name"), it.getString("text"), it.getInt("of")) }
            },
            List(steps?.length() ?: 0) { i -> step(steps!!.getJSONObject(i)) },
            o.optJSONObject("evidence")?.let(::evidence),
            List(before?.length() ?: 0) { before!!.getString(it) },
            thoughts(o),
            text(o, "ended")?.let { name -> ReplyEnd.entries.find { it.name == name } },
            o.optJSONArray("worked")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty(),
            o.optJSONArray("parts")?.let { a -> List(a.length()) { part(a.getJSONObject(it)) } }.orEmpty(),
            o.optString("earlier")
        )
    }

    private fun part(o: JSONObject) =
        AnswerPart(o.getString("text"), thoughts(o), o.getString("after"), o.optBoolean("noted"), o.optBoolean("cut"))

    private fun json(p: AnswerPart): JSONObject =
        JSONObject().put("text", p.text).put("after", p.after).put("thoughts", p.thoughts?.let(::json))
            .put("noted", p.noted).put("cut", p.cut)

    private fun step(o: JSONObject): ToolStep {
        val c = o.optJSONObject("change")
        return ToolStep(
            o.getString("text"),
            o.getString("shown"),
            o.getString("result"),
            c?.let {
                Change(
                    it.getString("path"),
                    it.getString("old"),
                    it.getString("new"),
                    Change.State.valueOf(it.getString("state"))
                )
            },
            text(o, "after"),
            thoughts(o)
        )
    }

    private fun evidence(o: JSONObject): Evidence {
        val sites = o.getJSONArray("sites")
        return Evidence(
            o.getInt("searches"),
            o.getInt("pages"),
            List(sites.length()) { sites.getString(it) },
            if (o.has("newest")) o.getString("newest") else null,
            o.getDouble("seconds"),
            o.getInt("letters"),
            o.getInt("links"),
            o.getInt("realLinks"),
            o.getInt("facts"),
            o.getInt("foundFacts")
        )
    }

    private fun json(e: Evidence): JSONObject = JSONObject().put("searches", e.searches).put("pages", e.pages)
        .put(
            "sites",
            JSONArray(e.sites)
        ).put("newest", e.newest).put("seconds", e.onlineSeconds).put("letters", e.letters)
        .put("links", e.links).put("realLinks", e.realLinks).put("facts", e.facts).put("foundFacts", e.foundFacts)

    private fun json(s: ToolStep): JSONObject {
        val o = JSONObject().put("text", s.text).put("shown", s.shown).put("result", s.result)
            .put("after", s.after).put("thoughts", s.thoughts?.let(::json))
        s.change?.let {
            o.put(
                "change",
                JSONObject().put("path", it.path).put("old", it.old).put("new", it.new).put("state", it.state.name)
            )
        }
        return o
    }

    private fun write(f: File, chat: Chat) {
        val list = JSONArray()
        chat.messages.forEach { m ->
            val o = JSONObject().put("user", m.fromUser).put("text", m.text)
            if (m.files.isNotEmpty()) {
                val files = JSONArray()
                m.files.forEach {
                    files.put(JSONObject().put("name", it.name).put("text", it.text).put("of", it.letters))
                }
                o.put("files", files)
            }
            if (m.steps.isNotEmpty()) o.put("steps", JSONArray(m.steps.map(::json)))
            m.evidence?.let { o.put("evidence", json(it)) }
            if (m.before.isNotEmpty()) o.put("before", JSONArray(m.before))
            m.thoughts?.let { o.put("thoughts", json(it)) }
            m.ended?.let { o.put("ended", it.name) }
            if (m.worked.isNotEmpty()) o.put("worked", JSONArray(m.worked))
            if (m.parts.isNotEmpty()) o.put("parts", JSONArray(m.parts.map(::json)))
            if (m.earlier.isNotEmpty()) o.put("earlier", m.earlier)
            list.put(o)
        }
        val json = JSONObject().put("messages", list).put("start", chat.contextStart).put("updated", chat.updated)
            .put("project", chat.project).put("toldFrom", chat.toldFrom).put("thinking", chat.thinking)
            .put("density", chat.density).put("notes", chat.notes)
        chat.told?.let {
            json.put(
                "told",
                JSONObject().put("internet", it.internet).put("project", it.project).put("day", it.day)
                    .put("knowsInternet", it.knowsInternet).put("knowsCode", it.knowsCode)
                    .put("wishes", it.wishes).put("level", it.level).put("model", it.model)
            )
        }
        val tmp = File(f.path + ".tmp")
        tmp.writeText(json.toString())
        tmp.renameTo(f)
    }
}
