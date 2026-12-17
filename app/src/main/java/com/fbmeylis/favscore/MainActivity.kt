package com.fbmeylis.favscore

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Same idea as the widget: a rail of crests on the left, the board for the chosen team on the right.
 * The "+" at the end of the rail opens team management (search, add, reorder, remove).
 */
class MainActivity : Activity() {
    private val io: ExecutorService = Executors.newSingleThreadExecutor()
    private lateinit var rail: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var updated: TextView

    private var sel: String = Store.ALL
    private var refreshing = false
    private var notice: String = ""

    // Team management panel, built once so typed text survives re-renders.
    private var editPanel: LinearLayout? = null
    private lateinit var search: EditText
    private lateinit var results: LinearLayout
    private lateinit var searchStatus: TextView
    private lateinit var teamList: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        rail = findViewById(R.id.rail)
        content = findViewById(R.id.content)
        scroll = findViewById(R.id.scroll)
        updated = findViewById(R.id.updated)
        findViewById<View>(R.id.btn_refresh).setOnClickListener { refresh() }

        // Persist the starting favourites on first launch so they can be edited.
        if (Store.updated(this) == 0L) Store.saveTeams(this, Store.teams(this))
        sel = Store.appSelection(this)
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

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = size
        tv.setTextColor(getColor(color))
        if (bold) tv.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        return tv
    }

    private fun choose(id: String) {
        sel = id
        if (id != EDIT) Store.setAppSelection(this, id)
        notice = ""
        render()
        scroll.scrollTo(0, 0)
    }

    private fun render() {
        val boards = Store.boards(this)
        if (sel != Store.ALL && sel != EDIT && boards.none { it.team.id == sel }) sel = Store.ALL
        renderRail(boards)
        content.removeAllViews()
        if (sel == EDIT) renderEdit(boards) else renderBoard(boards)
        val t = Ui.updatedLabel(this)
        updated.text = if (refreshing) "Updating…" else if (t.isEmpty()) "" else "Updated $t"
    }

    // ---- left rail ----

    private fun renderRail(boards: List<Board>) {
        rail.removeAllViews()
        rail.addView(railChip("All", sel == Store.ALL) { choose(Store.ALL) })
        for (b in boards) {
            val t = b.team
            val box = FrameLayout(this)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56))
            lp.topMargin = dp(6)
            box.layoutParams = lp
            if (t.id == sel) box.setBackgroundResource(R.drawable.slot_sel)
            val crest = Logos.get(this, t.id)
            if (crest != null) {
                val iv = ImageView(this)
                iv.setImageBitmap(crest)
                iv.scaleType = ImageView.ScaleType.FIT_CENTER
                iv.setPadding(dp(8), dp(8), dp(8), dp(8))
                box.addView(iv, FrameLayout.LayoutParams(-1, -1))
            } else {
                val tv = label(t.abbr.ifBlank { t.name.take(3).uppercase() }, 14f, R.color.txt, true)
                tv.gravity = Gravity.CENTER
                box.addView(tv, FrameLayout.LayoutParams(-1, -1))
            }
            if (b.live != null) {
                val dot = View(this)
                dot.setBackgroundResource(R.drawable.badge_live)
                val dlp = FrameLayout.LayoutParams(dp(10), dp(10), Gravity.TOP or Gravity.END)
                dlp.topMargin = dp(5)
                dlp.marginEnd = dp(5)
                box.addView(dot, dlp)
            }
            box.contentDescription = t.name
            box.setOnClickListener { choose(t.id) }
            rail.addView(box)
        }
        rail.addView(railChip("+", sel == EDIT) { choose(EDIT) })
    }

    private fun railChip(text: String, selected: Boolean, onClick: () -> Unit): TextView {
        val tv = label(text, if (text == "+") 24f else 15f, if (selected) R.color.on_accent else R.color.txt, true)
        tv.gravity = Gravity.CENTER
        tv.setBackgroundResource(if (selected) R.drawable.chip_sel else R.drawable.chip)
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46))
        lp.topMargin = dp(6)
        tv.layoutParams = lp
        if (text == "+") tv.contentDescription = "Add or edit teams"
        tv.setOnClickListener { onClick() }
        return tv
    }

    // ---- board ----

    private fun renderBoard(boards: List<Board>) {
        val inflater = LayoutInflater.from(this)
        val board = boards.firstOrNull { it.team.id == sel }

        val hero = inflater.inflate(R.layout.hero, content, false)
        val hb = ViewBinder(hero)
        Ui.hero(this, boards, board, hb)
        hb.show(R.id.w_refresh, false)
        content.addView(hero)

        if (notice.isNotEmpty()) {
            val tv = label(notice, 14f, R.color.loss)
            tv.setPadding(dp(6), dp(10), dp(6), 0)
            content.addView(tv)
        }

        val rows = Feed.rows(boards, sel)
        if (rows.isEmpty()) {
            val msg = when {
                boards.isEmpty() -> "No teams yet. Tap + on the left to add your first one."
                refreshing -> "Loading matches…"
                else -> "No matches to show yet. Tap ↻ to try again."
            }
            val tv = label(msg, 15f, R.color.txt2)
            tv.setPadding(dp(6), dp(18), dp(6), 0)
            content.addView(tv)
            return
        }
        for (row in rows) {
            when (row) {
                is Row.Head -> {
                    val v = inflater.inflate(R.layout.widget_header, content, false)
                    (v as TextView).text = row.title
                    v.setPadding(dp(6), dp(14), 0, dp(4))
                    content.addView(v)
                }
                is Row.Game -> {
                    val v = inflater.inflate(R.layout.widget_match, content, false)
                    Ui.fillMatch(this, row.team, row.match, ViewBinder(v))
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.bottomMargin = dp(6)
                    v.setOnClickListener { openInGoogle(row.match) }
                    content.addView(v, lp)
                }
            }
        }
    }

    private fun openInGoogle(m: Match) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Ui.searchUrl(m))))
        } catch (e: Exception) {
            // no browser installed: nothing to open
        }
    }

    // ---- team management ----

    private fun renderEdit(boards: List<Board>) {
        val panel = editPanel ?: buildEditPanel().also { editPanel = it }
        content.addView(panel)
        teamList.removeAllViews()
        for ((index, b) in boards.withIndex()) {
            val t = b.team
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setBackgroundResource(R.drawable.card_bg)
            row.setPadding(dp(10), dp(4), dp(4), dp(4))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = dp(6)

            val iv = ImageView(this)
            Logos.get(this, t.id)?.let { iv.setImageBitmap(it) }
            row.addView(iv, LinearLayout.LayoutParams(dp(28), dp(28)))

            val name = label(t.name, 17f, R.color.txt, true)
            name.setPadding(dp(10), 0, 0, 0)
            name.isSingleLine = true
            row.addView(name, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            if (index > 0) {
                val up = label("↑", 20f, R.color.accent)
                up.gravity = Gravity.CENTER
                up.contentDescription = "Move ${t.name} up"
                up.setOnClickListener { moveUp(t) }
                row.addView(up, LinearLayout.LayoutParams(dp(44), dp(44)))
            }
            val remove = label("✕", 17f, R.color.txt2)
            remove.gravity = Gravity.CENTER
            remove.contentDescription = "Remove ${t.name}"
            remove.setOnClickListener { confirmRemove(t) }
            row.addView(remove, LinearLayout.LayoutParams(dp(44), dp(44)))

            teamList.addView(row, lp)
        }
    }

    private fun buildEditPanel(): LinearLayout {
        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )

        val title = label("My teams", 22f, R.color.txt, true)
        title.setPadding(dp(6), dp(4), 0, 0)
        panel.addView(title)
        val hint = label("Search to add a team. The order here is the order of the rail.", 14f, R.color.txt2)
        hint.setPadding(dp(6), dp(2), dp(6), dp(6))
        panel.addView(hint)

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        search = EditText(this)
        search.hint = getString(R.string.search_hint)
        search.isSingleLine = true
        search.imeOptions = EditorInfo.IME_ACTION_SEARCH
        search.setTextColor(getColor(R.color.txt))
        search.setHintTextColor(getColor(R.color.txt2))
        search.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                doSearch()
                true
            } else false
        }
        bar.addView(search, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val go = Button(this)
        go.text = getString(R.string.search)
        go.setOnClickListener { doSearch() }
        bar.addView(go)
        panel.addView(bar)

        searchStatus = label("", 14f, R.color.txt2)
        searchStatus.setPadding(dp(6), dp(2), dp(6), dp(6))
        panel.addView(searchStatus)

        results = LinearLayout(this)
        results.orientation = LinearLayout.VERTICAL
        panel.addView(results)

        teamList = LinearLayout(this)
        teamList.orientation = LinearLayout.VERTICAL
        teamList.setPadding(0, dp(8), 0, 0)
        panel.addView(teamList)
        return panel
    }

    private fun doSearch() {
        val q = search.text.toString().trim()
        if (q.length < 2) return
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(search.windowToken, 0)
        results.removeAllViews()
        searchStatus.text = "Searching…"
        io.execute {
            var found: List<Espn.Found> = emptyList()
            var error: String? = null
            try {
                found = Espn.search(q)
            } catch (e: Exception) {
                error = "Search didn't go through. Check your internet connection and try again."
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) showResults(found, error)
            }
        }
    }

    private fun showResults(found: List<Espn.Found>, error: String?) {
        results.removeAllViews()
        if (error != null) {
            searchStatus.text = error
            return
        }
        val have = Store.teams(this).map { it.id }.toSet()
        searchStatus.text =
            if (found.isEmpty()) "No football team found with that name." else "Tap a team to add it."
        for (f in found.take(12)) {
            val already = f.id in have
            val tv = label(
                (if (already) "✓  " else "+  ") + f.name + (if (f.subtitle.isNotBlank()) "\n     ${f.subtitle}" else ""),
                16f, if (already) R.color.txt2 else R.color.txt
            )
            tv.setBackgroundResource(R.drawable.hero_bg)
            tv.setPadding(dp(14), dp(10), dp(14), dp(10))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = dp(6)
            if (!already) tv.setOnClickListener { addTeam(f) }
            results.addView(tv, lp)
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
        searchStatus.text = "${f.name} added."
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

    private fun confirmRemove(team: Team) {
        AlertDialog.Builder(this)
            .setMessage("Remove ${team.name} from your teams?")
            .setPositiveButton("Remove") { _, _ ->
                Store.saveTeams(this, Store.teams(this).filter { it.id != team.id })
                render()
                ScoreWidget.updateAll(this)
            }
            .setNegativeButton("Keep", null)
            .show()
    }

    // ---- data ----

    private fun refresh() {
        if (refreshing) return
        refreshing = true
        updated.text = "Updating…"
        val app = applicationContext
        io.execute {
            var error = ""
            try {
                val boards = Repo.refresh(app)
                Sched.planTick(app, null, boards)
                if (boards.isNotEmpty() && boards.all { it.results.isEmpty() && it.fixtures.isEmpty() && it.live == null }) {
                    error = "Scores didn't load. Check your internet connection, then tap ↻."
                }
            } catch (e: Exception) {
                error = "Scores didn't load. Check your internet connection, then tap ↻."
            }
            runOnUiThread {
                refreshing = false
                notice = error
                if (!isFinishing && !isDestroyed) render()
            }
        }
    }

    companion object {
        private const val EDIT = "edit"
    }
}
