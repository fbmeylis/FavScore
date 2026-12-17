package com.fbmeylis.favscore

/** What the board lists, for the widget and the app alike. */
sealed class Row {
    class Head(val title: String) : Row()
    class Game(val team: Team, val match: Match) : Row()
}

object Feed {
    /** sel is a team id, or Store.ALL for every favourite together. */
    fun rows(boards: List<Board>, sel: String): List<Row> {
        val board = boards.firstOrNull { it.team.id == sel }
        return if (board == null) agenda(boards) else timeline(board)
    }

    /** One team: latest results on top, then what is coming up, then older results. */
    private fun timeline(b: Board): List<Row> {
        val out = ArrayList<Row>()
        val t = b.team
        if (b.live != null) {
            out.add(Row.Head("Live now"))
            out.add(Row.Game(t, b.live))
        }
        val latest = b.results.take(if (b.live != null) 1 else 2)
        val earlier = b.results.drop(latest.size)
        if (latest.isNotEmpty()) {
            out.add(Row.Head(if (latest.size == 1) "Last match" else "Last matches"))
            latest.forEach { out.add(Row.Game(t, it)) }
        }
        if (b.fixtures.isNotEmpty()) {
            out.add(Row.Head("Coming up"))
            b.fixtures.forEach { out.add(Row.Game(t, it)) }
        } else if (b.results.isNotEmpty()) {
            out.add(Row.Head("No upcoming matches scheduled yet"))
        }
        if (earlier.isNotEmpty()) {
            out.add(Row.Head("Earlier results"))
            earlier.forEach { out.add(Row.Game(t, it)) }
        }
        return out
    }

    /** Every favourite together: live matches, then the next fixtures, then the newest results. */
    private fun agenda(boards: List<Board>): List<Row> {
        val live = ArrayList<Row.Game>()
        val coming = ArrayList<Row.Game>()
        val done = ArrayList<Row.Game>()
        val seen = HashSet<String>()
        for (b in boards) {
            b.live?.let { if (seen.add(it.id)) live.add(Row.Game(b.team, it)) }
            for (m in b.fixtures) if (seen.add(m.id)) coming.add(Row.Game(b.team, m))
            for (m in b.results) if (seen.add(m.id)) done.add(Row.Game(b.team, m))
        }
        val out = ArrayList<Row>()
        if (live.isNotEmpty()) {
            out.add(Row.Head("Live now"))
            out.addAll(live)
        }
        if (coming.isNotEmpty()) {
            out.add(Row.Head("Coming up"))
            out.addAll(coming.sortedBy { it.match.time }.take(12))
        }
        if (done.isNotEmpty()) {
            out.add(Row.Head("Latest results"))
            out.addAll(done.sortedByDescending { it.match.time }.take(12))
        }
        return out
    }
}
