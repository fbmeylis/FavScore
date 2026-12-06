package com.fbmeylis.favscore

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val io: ExecutorService = Executors.newSingleThreadExecutor()
    private lateinit var list: LinearLayout
    private lateinit var results: LinearLayout
    private lateinit var status: TextView
    private lateinit var updated: TextView
    private lateinit var search: EditText
    private var refreshing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        list = findViewById(R.id.list)
        results = findViewById(R.id.results)
        status = findViewById(R.id.status)
        updated = findViewById(R.id.updated)
        search = findViewById(R.id.search)

        findViewById<Button>(R.id.btn_refresh).setOnClickListener { refresh() }
        findViewById<Button>(R.id.btn_search).setOnClickListener { doSearch() }
        search.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                doSearch()
                true
            } else false
        }

        // Persist the starting favourites on first launch so they can be edited.
        if (Store.updated(this) == 0L) Store.saveTeams(this, Store.teams(this))
        Sched.ensurePeriodic(this)
    }

    override fun onResume() {
        super.onResume()
        render()
        if (System.currentTimeMillis() - Store.updated(this) > 60_000L) refresh()
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdown()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun render() {
        val boards = Store.boards(this)
        val inflater = LayoutInflater.from(this)
        list.removeAllViews()
        for (b in boards) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            val rowLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            rowLp.bottomMargin = dp(8)

            val card = inflater.inflate(R.layout.widget_item, row, false)
            card.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            Ui.fill(this, b, ViewBinder(card))
            card.setOnClickListener { showMatches(b) }
            row.addView(card)

            val up = TextView(this)
            up.text = "↑"
            up.textSize = 18f
            up.gravity = Gravity.CENTER
            up.setTextColor(getColor(R.color.accent))
            up.setPadding(dp(12), dp(12), dp(6), dp(12))
            up.contentDescription = "Move ${b.team.name} up"
            up.setOnClickListener { moveUp(b.team) }
            row.addView(up)

            val remove = TextView(this)
            remove.text = "✕"
            remove.textSize = 18f
            remove.gravity = Gravity.CENTER
            remove.setTextColor(getColor(R.color.txt2))
            remove.setPadding(dp(8), dp(12), dp(4), dp(12))
            remove.contentDescription = "Remove ${b.team.name}"
            remove.setOnClickListener { confirmRemove(b.team) }
            row.addView(remove)

            list.addView(row, rowLp)
        }
        val t = Ui.updatedLabel(this)
        updated.text = if (t.isEmpty()) "" else "Updated $t"
        if (!refreshing) status.text = if (boards.isEmpty()) "No teams yet — search above to add one." else ""
    }

    private fun refresh() {
        if (refreshing) return
        refreshing = true
        status.text = "Updating…"
        val app = applicationContext
        io.execute {
            var error: String? = null
            try {
                val boards = Repo.refresh(app)
                Sched.planTick(app, null, boards)
                if (boards.isNotEmpty() && boards.all { it.last == null && it.next == null && it.live == null }) {
                    error = "Couldn't load scores. Check your internet connection."
                }
            } catch (e: Exception) {
                error = "Couldn't update: ${e.message ?: "network error"}"
            }
            runOnUiThread {
                refreshing = false
                if (!isFinishing && !isDestroyed) {
                    render()
                    status.text = error ?: status.text
                }
            }
        }
    }

    private fun doSearch() {
        val q = search.text.toString().trim()
        if (q.length < 2) return
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(search.windowToken, 0)
        results.removeAllViews()
        status.text = "Searching…"
        io.execute {
            var found: List<Espn.Found> = emptyList()
            var error: String? = null
            try {
                found = Espn.search(q)
            } catch (e: Exception) {
                error = "Search failed. Check your internet connection."
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) showResults(found, error)
            }
        }
    }

    private fun showResults(found: List<Espn.Found>, error: String?) {
        results.removeAllViews()
        if (error != null) {
            status.text = error
            return
        }
        val have = Store.teams(this).map { it.id }.toSet()
        status.text = if (found.isEmpty()) "No football teams found for that name." else "Tap a team to add it:"
        for (f in found.take(12)) {
            val tv = TextView(this)
            val already = f.id in have
            tv.text = (if (already) "✓  " else "＋  ") + f.name +
                (if (f.subtitle.isNotBlank()) "  ·  ${f.subtitle}" else "")
            tv.textSize = 15f
            tv.setTextColor(getColor(if (already) R.color.txt2 else R.color.txt))
            tv.setBackgroundResource(R.drawable.card_bg)
            tv.setPadding(dp(14), dp(11), dp(14), dp(11))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = dp(6)
            if (!already) tv.setOnClickListener { addTeam(f) }
            results.addView(tv, lp)
        }
        if (found.isNotEmpty()) {
            val close = TextView(this)
            close.text = "Close results"
            close.setTextColor(getColor(R.color.accent))
            close.setPadding(dp(4), dp(6), dp(4), dp(10))
            close.setOnClickListener {
                results.removeAllViews()
                status.text = ""
            }
            results.addView(close)
        }
    }

    private fun addTeam(f: Espn.Found) {
        val teams = Store.teams(this)
        if (teams.none { it.id == f.id }) {
            // Name only for now; the refresh fills in the crest and short name.
            Store.saveTeams(this, teams + Team(f.id, f.name, "", ""))
        }
        results.removeAllViews()
        search.setText("")
        render()
        ScoreWidget.updateAll(this)
        refresh()
    }

    private fun moveUp(team: Team) {
        val teams = Store.teams(this).toMutableList()
        val i = teams.indexOfFirst { it.id == team.id }
        if (i <= 0) return
        teams.removeAt(i)
        teams.add(i - 1, team)
        Store.saveTeams(this, teams)
        render()
        ScoreWidget.updateAll(this)
    }

    /** All known matches of one team; tapping one opens it in Google. */
    private fun showMatches(b: Board) {
        val matches = listOfNotNull(b.live) + b.fixtures + b.results
        if (matches.isEmpty()) return
        val day = java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault())
        val lines = matches.map { m ->
            val date = day.format(java.util.Date(m.time))
            val mid = if (m.state == "pre") "vs" else "${m.home.score}–${m.away.score}"
            val tag = if (m.state == "in") "  ·  LIVE ${m.detail}" else ""
            "$date  ·  ${m.home.name} $mid ${m.away.name}$tag"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(b.team.name)
            .setItems(lines) { _, which ->
                try {
                    startActivity(
                        android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(Ui.searchUrl(matches[which]))
                        )
                    )
                } catch (e: Exception) {
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun confirmRemove(team: Team) {
        AlertDialog.Builder(this)
            .setMessage("Remove ${team.name} from your favourites?")
            .setPositiveButton("Remove") { _, _ ->
                Store.saveTeams(this, Store.teams(this).filter { it.id != team.id })
                render()
                ScoreWidget.updateAll(this)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
