package org.shadowboard.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.shadowboard.app.chess.Chess
import org.shadowboard.app.chess.Outcome
import org.shadowboard.app.match.MatchConfig
import org.shadowboard.app.match.Mode
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SavedGame(val id: Long, val title: String, val result: String, val pgn: String)

/** Games the user chose to keep. Stored only in app-private storage, never automatically. */
class Library(context: Context) {
    private val file = File(context.applicationContext.filesDir, "library.json")

    @Synchronized
    fun all(): List<SavedGame> = try {
        val a = JSONArray(file.readText())
        (0 until a.length()).map { i -> a.getJSONObject(i).let { SavedGame(it.getLong("id"), it.getString("title"), it.getString("result"), it.getString("pgn")) } }
            .sortedByDescending { it.id }
    } catch (e: Exception) {
        emptyList()
    }

    @Synchronized
    fun save(game: SavedGame) {
        val items = all().filter { it.id != game.id } + game
        val a = JSONArray()
        for (g in items.sortedByDescending { it.id }.take(200)) a.put(JSONObject().put("id", g.id).put("title", g.title).put("result", g.result).put("pgn", g.pgn))
        val tmp = File(file.parentFile, "library.json.tmp")
        tmp.writeText(a.toString())
        if (!tmp.renameTo(file)) file.writeText(a.toString())
    }

    @Synchronized
    fun delete(id: Long) {
        val a = JSONArray()
        for (g in all().filter { it.id != id }) a.put(JSONObject().put("id", g.id).put("title", g.title).put("result", g.result).put("pgn", g.pgn))
        file.writeText(a.toString())
    }

    companion object {
        fun pgn(game: Chess, outcome: Outcome?, mode: Mode, myWhite: Boolean, opponent: String, config: MatchConfig): String {
            val date = SimpleDateFormat("yyyy.MM.dd", Locale.ROOT).format(Date())
            val me = "You"
            val white = if (mode == Mode.LOCAL) "White" else if (myWhite) me else opponent
            val black = if (mode == Mode.LOCAL) "Black" else if (myWhite) opponent else me
            val result = outcome?.result ?: "*"
            return buildString {
                append("[Event \"Shadowboard\"]\n")
                append("[Date \"$date\"]\n")
                append("[White \"$white\"]\n")
                append("[Black \"$black\"]\n")
                append("[Result \"$result\"]\n")
                append("[TimeControl \"${if (config.timed) "${config.minutes * 60}+${config.increment}" else "-"}\"]\n")
                if (game.initial.trim() != Chess.START) append("[SetUp \"1\"]\n[FEN \"${game.initial.trim()}\"]\n")
                outcome?.let { append("[Termination \"${it.reason}\"]\n") }
                append('\n')
                append(game.moveText())
                if (game.moveText().isNotEmpty()) append(' ')
                append(result).append('\n')
            }
        }
    }
}
