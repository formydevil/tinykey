package com.saturnstudio.tinykey

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

class TinykeyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.open(this)
        Engine.open(this)
    }
}

enum class Lang(val code: String, val label: String, val short: String) {
    AUTO("auto", "자동", "자동"), KO("ko", "한국어", "한"), EN("en", "English", "EN");

    val next get() = entries[(ordinal + 1) % entries.size]
    val menu get() = if (this == AUTO) "자동 (한국어·English)" else label
}

/** One recognized utterance. Stays on this device. */
data class Dictation(val text: String, val seconds: Double, val ms: Int, val date: Long = System.currentTimeMillis(),
                     val id: String = UUID.randomUUID().toString())

/**
 * What tinykey keeps, for the app and the keyboard alike: they are one process. Main thread only. Nothing here touches
 * the network (the app has no permission for it): text and settings stay in the app's own storage.
 */
@SuppressLint("StaticFieldLeak")          // the application context
object Store {
    const val HISTORY_LIMIT = 200
    private const val TAG = "tinykey"
    private lateinit var prefs: SharedPreferences
    private lateinit var historyFile: AtomicFile
    private lateinit var clipboardFile: AtomicFile
    private lateinit var memosFile: AtomicFile
    private lateinit var wordsFile: AtomicFile
    private val writer = Executors.newSingleThreadExecutor()

    private var langState by mutableStateOf(Lang.AUTO)
    private var saveHistoryState by mutableStateOf(true)
    private var fitKeysState by mutableStateOf(true)
    private var learnWordsState by mutableStateOf(true)
    private var touchFitState by mutableStateOf(TouchFit())

    var history by mutableStateOf(listOf<Dictation>())
        private set
    var clips by mutableStateOf(listOf<ClipItem>())
        private set
    var memos by mutableStateOf(listOf<MemoItem>())
        private set
    var words by mutableStateOf(listOf<WordEntry>())
        private set
    var nextWords by mutableStateOf(listOf<NextEntry>())
        private set
    var lastResult by mutableStateOf<Dictation?>(null)
        private set
    /** Typed by the keyboard since this process began. */
    var keyboardDictations by mutableIntStateOf(0)
        private set
    /** The app's own screen is in front. */
    var appVisible = false

    fun open(context: Context) {
        prefs = context.getSharedPreferences("tinykey", Context.MODE_PRIVATE)
        historyFile = AtomicFile(File(context.filesDir, "history.json"))
        clipboardFile = AtomicFile(File(context.filesDir, "clipboard.json"))
        memosFile = AtomicFile(File(context.filesDir, "memos.json"))
        wordsFile = AtomicFile(File(context.filesDir, "words.json"))
        langState = Lang.entries.firstOrNull { it.code == prefs.getString("lang", null) } ?: Lang.AUTO
        saveHistoryState = prefs.getBoolean("saveHistory", true)
        fitKeysState = prefs.getBoolean("fitKeys", true)
        learnWordsState = prefs.getBoolean("learnWords", true)
        touchFitState = readFit()
        history = readHistory()
        clips = readClips()
        memos = readMemos()
        val loaded = readWords()
        words = loaded.words
        nextWords = loaded.nexts
    }

    // settings

    var lang: Lang
        get() = langState
        set(v) { langState = v; prefs.edit().putString("lang", v.code).apply() }

    var saveHistory: Boolean
        get() = saveHistoryState
        set(v) {
            if (saveHistoryState && !v) clearHistory()
            saveHistoryState = v
            prefs.edit().putBoolean("saveHistory", v).apply()
        }

    /** The letter keys follow the hand. */
    var fitKeys: Boolean
        get() = fitKeysState
        set(v) { fitKeysState = v; prefs.edit().putBoolean("fitKeys", v).apply() }

    /** Learns typed words locally for personal autocomplete. */
    var learnWords: Boolean
        get() = learnWordsState
        set(v) { learnWordsState = v; prefs.edit().putBoolean("learnWords", v).apply() }

    /** The microphone stays open while the keyboard is there. */
    var keepMic by observedFlag("keepMic")

    /** The keyboard shows the letter keys instead of the big button ... */
    var letters by flag("letters", false)
    /** ... for Korean. */
    var hangul by flag("hangul", true)

    var onboarded by observedFlag("onboarded")
    var usedElsewhere by observedFlag("usedElsewhere")
    var fitOffered by observedFlag("fitOffered")

    private val stepState by lazy { mutableIntStateOf(prefs.getInt("onboardingStep", 0)) }
    var onboardingStep: Int
        get() = stepState.intValue
        set(v) { stepState.intValue = v; prefs.edit().putInt("onboardingStep", v).apply() }

    var practiced: Set<String>?
        get() = prefs.getStringSet("practiced", null)
        set(v) { prefs.edit().putStringSet("practiced", v).apply() }

    private class Flag(val name: String, val default: Boolean) {
        operator fun getValue(s: Store, p: Any?) = s.prefs.getBoolean(name, default)
        operator fun setValue(s: Store, p: Any?, v: Boolean) { s.prefs.edit().putBoolean(name, v).apply() }
    }

    private class ObservedFlag(val name: String) {
        private val state by lazy { mutableStateOf(prefs.getBoolean(name, false)) }
        operator fun getValue(s: Store, p: Any?) = state.value
        operator fun setValue(s: Store, p: Any?, v: Boolean) { state.value = v; prefs.edit().putBoolean(name, v).apply() }
    }

    private fun flag(name: String, default: Boolean) = Flag(name, default)
    private fun observedFlag(name: String) = ObservedFlag(name)

    // where the thumbs land

    var touchFit: TouchFit
        get() = touchFitState
        set(v) {
            touchFitState = v
            val json = JSONObject()
            v.spots.forEach { (key, s) -> json.put(key.toString(), JSONArray(listOf(s.x, s.y, s.n))) }
            prefs.edit().putString("touchFit", json.toString()).apply()
        }

    private fun readFit(): TouchFit = runCatching {
        val json = JSONObject(prefs.getString("touchFit", null) ?: return TouchFit())
        TouchFit(json.keys().asSequence().associate { key ->
            val a = json.getJSONArray(key)
            key[0] to TouchFit.Spot(a.getDouble(0), a.getDouble(1), a.getDouble(2))
        })
    }.getOrDefault(TouchFit())

    // history

    /** [byKeyboard]: typed into a field, of this app or another. [secret]: the field asked not to be remembered. */
    fun add(item: Dictation, byKeyboard: Boolean, secret: Boolean = false) {
        if (!secret) {
            lastResult = item
            if (saveHistory) { history = (listOf(item) + history).take(HISTORY_LIMIT); writeHistory() }
        }
        if (byKeyboard) {
            keyboardDictations += 1
            if (!appVisible && !usedElsewhere) usedElsewhere = true
        }
    }

    fun delete(item: Dictation) {
        history = history.filter { it.id != item.id }
        if (lastResult?.id == item.id) lastResult = null
        writeHistory()
    }

    fun clearHistory() {
        history = emptyList()
        lastResult = null
        writeHistory()
    }

    private fun writeHistory() {
        val items = history
        writer.execute {
            val json = JSONArray()
            items.forEach {
                json.put(JSONObject().put("id", it.id).put("text", it.text).put("date", it.date).put("seconds", it.seconds).put("ms", it.ms))
            }
            val out = historyFile.startWrite()
            try {
                out.write(json.toString().toByteArray())
                historyFile.finishWrite(out)
            } catch (e: Exception) {
                historyFile.failWrite(out)
                log("writing the history failed: $e")
            }
        }
    }

    private fun readHistory(): List<Dictation> = runCatching {
        val json = JSONArray(String(historyFile.readFully()))
        (0 until json.length()).map { json.getJSONObject(it) }.map {
            Dictation(it.getString("text"), it.getDouble("seconds"), it.getInt("ms"), it.getLong("date"), it.getString("id"))
        }
    }.getOrDefault(emptyList())

    // clipboard

    private var lastClipSignature: String?
        get() = prefs.getString("lastClipSig", null)
        set(v) { prefs.edit().putString("lastClipSig", v).apply() }

    fun recordClip(text: String, signature: String? = null): Boolean {
        if (signature != null && signature == lastClipSignature) return false
        if (signature != null) lastClipSignature = signature
        val next = ClipboardHistory.add(clips, text)
        if (next == clips) return false
        clips = next
        writeClips()
        return true
    }

    fun deleteClip(id: String) {
        val next = ClipboardHistory.delete(clips, id)
        if (next == clips) return
        clips = next
        writeClips()
    }

    fun clearClips() {
        if (clips.isEmpty()) return
        clips = emptyList()
        writeClips()
    }

    private fun writeClips() {
        val items = clips
        writer.execute {
            val json = JSONArray()
            items.forEach { json.put(JSONObject().put("id", it.id).put("text", it.text).put("date", it.date)) }
            val out = clipboardFile.startWrite()
            try {
                out.write(json.toString().toByteArray())
                clipboardFile.finishWrite(out)
            } catch (e: Exception) {
                clipboardFile.failWrite(out)
                log("writing the clipboard failed: $e")
            }
        }
    }

    private fun readClips(): List<ClipItem> = runCatching {
        val json = JSONArray(String(clipboardFile.readFully()))
        (0 until json.length()).map { json.getJSONObject(it) }.map {
            ClipItem(it.getString("text"), it.getLong("date"), it.getString("id"))
        }.take(ClipboardHistory.LIMIT)
    }.getOrDefault(emptyList())

    // saved memos

    fun addMemo(text: String): Boolean {
        val next = MemoStore.add(memos, text)
        if (next == memos) return false
        memos = next
        writeMemos()
        return true
    }

    fun updateMemo(id: String, text: String) {
        val next = MemoStore.update(memos, id, text)
        if (next == memos) return
        memos = next
        writeMemos()
    }

    fun deleteMemo(id: String) {
        val next = MemoStore.delete(memos, id)
        if (next == memos) return
        memos = next
        writeMemos()
    }

    fun moveMemo(id: String, delta: Int) {
        val next = MemoStore.move(memos, id, delta)
        if (next == memos) return
        memos = next
        writeMemos()
    }

    private fun writeMemos() {
        val items = memos
        writer.execute {
            val json = JSONArray()
            items.forEach { json.put(JSONObject().put("id", it.id).put("text", it.text).put("date", it.date)) }
            val out = memosFile.startWrite()
            try {
                out.write(json.toString().toByteArray())
                memosFile.finishWrite(out)
            } catch (e: Exception) {
                memosFile.failWrite(out)
                log("writing the memos failed: $e")
            }
        }
    }

    private fun readMemos(): List<MemoItem> = runCatching {
        val json = JSONArray(String(memosFile.readFully()))
        (0 until json.length()).map { json.getJSONObject(it) }.map {
            MemoItem(it.getString("text"), it.getLong("date"), it.getString("id"))
        }.take(MemoStore.LIMIT)
    }.getOrDefault(emptyList())

    // learned words & autocomplete

    private val wordSnapshot get() = WordMemory.Snapshot(words, nextWords)

    fun suggestionsFor(before: String): List<Suggestion> =
        WordMemory.suggest(wordSnapshot, before, memos)

    fun nextSuggestionsAfter(accepted: String): List<Suggestion> =
        WordMemory.suggestNextAfterAccepted(wordSnapshot, accepted, memos)

    fun learnBefore(before: String) {
        if (!learnWords || before.isBlank()) return
        val next = WordMemory.learnBefore(wordSnapshot, before)
        applyWords(next)
    }

    fun learnAccepted(prevWord: String?, text: String) {
        if (!learnWords || text.isBlank()) return
        val next = WordMemory.learnAccepted(wordSnapshot, prevWord, text)
        applyWords(next)
    }

    fun bulkAddWords(raw: String): Int {
        val (next, added) = WordMemory.bulkAdd(wordSnapshot, raw)
        if (added > 0) applyWords(next)
        return added
    }

    fun forgetWord(text: String) {
        applyWords(WordMemory.forget(wordSnapshot, text))
    }

    fun clearWords() {
        if (words.isEmpty() && nextWords.isEmpty()) return
        words = emptyList()
        nextWords = emptyList()
        writeWords()
    }

    private fun applyWords(next: WordMemory.Snapshot) {
        if (next.words == words && next.nexts == nextWords) return
        words = next.words
        nextWords = next.nexts
        writeWords()
    }

    private fun writeWords() {
        val ws = words
        val ns = nextWords
        writer.execute {
            val root = JSONObject()
            val wArr = JSONArray()
            ws.forEach { wArr.put(JSONObject().put("t", it.text).put("c", it.count).put("d", it.lastUsed)) }
            val nArr = JSONArray()
            ns.forEach { nArr.put(JSONObject().put("p", it.prev).put("n", it.next).put("c", it.count).put("d", it.lastUsed)) }
            root.put("words", wArr).put("nexts", nArr)
            val out = wordsFile.startWrite()
            try {
                out.write(root.toString().toByteArray())
                wordsFile.finishWrite(out)
            } catch (e: Exception) {
                wordsFile.failWrite(out)
                log("writing the words failed: $e")
            }
        }
    }

    private fun readWords(): WordMemory.Snapshot = runCatching {
        val root = JSONObject(String(wordsFile.readFully()))
        val wArr = root.optJSONArray("words") ?: JSONArray()
        val nArr = root.optJSONArray("nexts") ?: JSONArray()
        val ws = (0 until wArr.length()).map { wArr.getJSONObject(it) }.map {
            WordEntry(it.getString("t"), it.getInt("c"), it.getLong("d"))
        }.take(WordMemory.WORD_LIMIT)
        val ns = (0 until nArr.length()).map { nArr.getJSONObject(it) }.map {
            NextEntry(it.getString("p"), it.getString("n"), it.getInt("c"), it.getLong("d"))
        }.take(WordMemory.NEXT_LIMIT)
        WordMemory.Snapshot(ws, ns)
    }.getOrDefault(WordMemory.Snapshot())

    /** Times and errors for debugging; never what was said or typed. */
    fun log(message: String) { Log.i(TAG, message) }
}
