package com.example.island

import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout

// Routines: a trigger phrase plus a list of steps. Build, edit, reorder, test and delete.
class RoutinesPage(act: OrbActivity) : Page(act) {
    override val title = "Routines"
    override val code = "03 // protocols"
    private var holder: FrameLayout? = null
    private var editing: Routine? = null
    private var editIndex = -1
    private var list: MutableList<Routine> = ArrayList()

    override fun build(): View {
        val f = FrameLayout(act)
        holder = f
        showList(false)
        return f
    }

    override fun onBack(): Boolean {
        if (editing != null) {
            editing = null
            showList(true)
            return true
        }
        return false
    }

    private fun swap(v: View, animate: Boolean) {
        val f = holder ?: return
        f.removeAllViews()
        f.addView(v, FrameLayout.LayoutParams(-1, -1))
        if (animate) {
            v.alpha = 0f
            v.translationX = ui.dpf(24f)
            v.animate().alpha(1f).translationX(0f).setDuration(240).start()
        }
    }

    // ---------- the list of routines ----------

    private fun showList(animate: Boolean) {
        list = Routines.load(act)
        val col = ui.column()
        col.addView(ui.note("Say the phrase and Jarvis runs every step in order. For example \"I'm home\": Wi-Fi on, play my chill playlist, say welcome back."))
        col.addView(ui.button("New routine", true) {
            editing = Routine("", ArrayList())
            editIndex = -1
            showEditor()
        })
        if (list.isEmpty()) {
            val empty = ui.card()
            empty.addView(ui.mono("No routines yet", 11f))
            empty.addView(ui.note("Tap New routine to build your first one."))
            col.addView(empty, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(14) })
        }
        for ((i, r) in list.withIndex()) {
            val c = ui.card()
            (c.layoutParams as LinearLayout.LayoutParams).topMargin = if (i == 0) ui.dp(14) else 0
            val top = LinearLayout(act)
            top.orientation = LinearLayout.HORIZONTAL
            top.gravity = Gravity.CENTER_VERTICAL
            val tcol = ui.column()
            tcol.addView(ui.mono(String.format("protocol %02d", i + 1), 9f))
            tcol.addView(ui.heading("\u201C" + r.phrase + "\u201D", 17f))
            tcol.addView(ui.text(r.steps.size.toString() + (if (r.steps.size == 1) " step" else " steps"), 12f, Hud.DIM))
            top.addView(tcol, LinearLayout.LayoutParams(0, -2, 1f))
            top.addView(small(Glyph.UP) { move(i, -1) })
            top.addView(small(Glyph.DOWN) { move(i, 1) })
            c.addView(top)
            val steps = ui.text(r.steps.take(4).joinToString("\n") { "\u203A  " + Routines.label(it) } + if (r.steps.size > 4) "\n\u2026" else "", 13f, Hud.DIM)
            steps.setPadding(0, ui.dp(8), 0, 0)
            c.addView(steps)
            val btns = LinearLayout(act)
            btns.orientation = LinearLayout.HORIZONTAL
            btns.addView(ui.button("Test") { test(r) }, LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = ui.dp(12); rightMargin = ui.dp(4) })
            btns.addView(ui.button("Edit") {
                editing = Routine(r.phrase, ArrayList(r.steps))
                editIndex = i
                showEditor()
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = ui.dp(12); leftMargin = ui.dp(4); rightMargin = ui.dp(4) })
            btns.addView(ui.button("Delete") { confirmDelete(i) }, LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = ui.dp(12); leftMargin = ui.dp(4) })
            c.addView(btns)
            col.addView(c)
        }
        val sv = ui.scroll(col)
        scroll = sv
        swap(sv, animate)
        act.refresh()
    }

    private fun small(g: Glyph, onClick: () -> Unit): View {
        val b = ui.iconButton(g, 36, false, onClick)
        (b.layoutParams as LinearLayout.LayoutParams).leftMargin = ui.dp(6)
        return b
    }

    private fun move(i: Int, d: Int) {
        val j = i + d
        if (j < 0 || j >= list.size) return
        val r = list.removeAt(i)
        list.add(j, r)
        Routines.save(act, list)
        showList(false)
    }

    private var deleteArmed = -1

    private fun confirmDelete(i: Int) {
        if (deleteArmed != i) {
            deleteArmed = i
            act.toast("Tap Delete again to remove it.")
            return
        }
        deleteArmed = -1
        list.removeAt(i)
        Routines.save(act, list)
        showList(false)
    }

    private fun test(r: Routine) {
        act.assistant?.runRoutineNow(r)
    }

    // ---------- the editor ----------

    private fun showEditor() {
        val r = editing ?: return
        val col = ui.column()
        col.addView(ui.label("TRIGGER PHRASE"))
        val phrase = ui.input("What you'll say, like \"movie time\"")
        phrase.setText(r.phrase)
        col.addView(phrase)
        col.addView(ui.note("Keep it short and distinct, two or three words works best."))

        col.addView(ui.label("STEPS, IN ORDER"))
        val stepsBox = ui.column()
        col.addView(stepsBox)
        fun redraw() {
            stepsBox.removeAllViews()
            if (r.steps.isEmpty()) stepsBox.addView(ui.note("No steps yet. Add some below."))
            for ((i, s) in r.steps.withIndex()) stepsBox.addView(stepRow(r, i, s) { redraw() })
        }
        redraw()

        col.addView(ui.label("ADD A STEP"))
        val pick = ui.column()
        val rowHolder = ui.column()
        var row: LinearLayout? = null
        for ((n, k) in Routines.kinds.withIndex()) {
            if (n % 2 == 0) {
                row = LinearLayout(act)
                row.orientation = LinearLayout.HORIZONTAL
                rowHolder.addView(row)
            }
            val b = ui.chip(k.label) {
                r.steps.add(Step(k.action, k.choices.firstOrNull() ?: "", ""))
                redraw()
            }
            b.gravity = Gravity.CENTER
            row?.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = ui.dp(8); rightMargin = ui.dp(4); leftMargin = ui.dp(4) })
        }
        if (row != null && row.childCount == 1) row.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
        pick.addView(rowHolder)
        col.addView(pick)

        val btns = LinearLayout(act)
        btns.orientation = LinearLayout.HORIZONTAL
        btns.addView(ui.button("Test") {
            r.phrase = phrase.text.toString().trim()
            test(r)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = ui.dp(18); rightMargin = ui.dp(5) })
        btns.addView(ui.button("Save", true) {
            r.phrase = phrase.text.toString().trim()
            if (r.phrase.isEmpty()) {
                act.toast("Give it a trigger phrase first.")
                return@button
            }
            if (r.steps.isEmpty()) {
                act.toast("Add at least one step.")
                return@button
            }
            val all = Routines.load(act)
            if (editIndex in all.indices) all[editIndex] = r else all.add(r)
            Routines.save(act, all)
            editing = null
            act.toast("Routine saved.")
            showList(true)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = ui.dp(18); leftMargin = ui.dp(5) })
        col.addView(btns)
        col.addView(ui.button("Cancel") {
            editing = null
            showList(true)
        })

        val sv = ui.scroll(col)
        scroll = sv
        swap(sv, true)
    }

    private fun stepRow(r: Routine, i: Int, s: Step, redraw: () -> Unit): View {
        val k = Routines.kind(s.action)
        val c = LinearLayout(act)
        c.orientation = LinearLayout.VERTICAL
        c.setPadding(ui.dp(14), ui.dp(10), ui.dp(10), ui.dp(12))
        c.background = ui.glass(16f, false)
        c.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) }

        val top = LinearLayout(act)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.addView(ui.mono(String.format("%02d", i + 1), 11f), LinearLayout.LayoutParams(ui.dp(28), -2))
        top.addView(ui.text(k?.label ?: s.action, 15f, Hud.TEXT, Hud.medium), LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(small(Glyph.UP) {
            if (i > 0) {
                val x = r.steps.removeAt(i)
                r.steps.add(i - 1, x)
                redraw()
            }
        })
        top.addView(small(Glyph.DOWN) {
            if (i < r.steps.size - 1) {
                val x = r.steps.removeAt(i)
                r.steps.add(i + 1, x)
                redraw()
            }
        })
        top.addView(small(Glyph.CLOSE) {
            r.steps.removeAt(i)
            redraw()
        })
        c.addView(top)

        if (k != null && k.choices.isNotEmpty()) {
            val sel = k.choices.indexOf(s.target).coerceAtLeast(0)
            c.addView(ui.segmented(k.choices.map { it.replaceFirstChar { ch -> ch.uppercase() } }, sel) { n ->
                r.steps[i] = Step(s.action, k.choices[n], r.steps[i].extra)
            })
        }
        if (k == null || k.targetHint.isNotEmpty()) {
            val t = field(k?.targetHint ?: "Target", s.target) { v -> r.steps[i] = Step(r.steps[i].action, v, r.steps[i].extra) }
            c.addView(t)
        }
        if (k != null && k.extraHint.isNotEmpty()) {
            val x = field(k.extraHint, s.extra) { v -> r.steps[i] = Step(r.steps[i].action, r.steps[i].target, v) }
            c.addView(x)
        }
        return c
    }

    private fun field(hint: String, value: String, onChange: (String) -> Unit): EditText {
        val e = ui.input(hint)
        e.setText(value)
        e.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                onChange(s?.toString() ?: "")
            }
        })
        return e
    }
}
