package com.henry.htmlshell

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Native editor for the user-editable HTTPS host allowlist.
 *
 * Built-ins (ALLOWED_HTTPS_HOSTS) are listed read-only — they are compile-time
 * constants and cannot be changed from here. Extras are add / remove / reset and
 * persist to SharedPreferences "htmlshell_network" / "allowed_https_extras" via
 * the helpers in NetworkPolicy.kt.
 *
 * Reached only from the Settings shortcut (portsRequested).
 */
object AllowlistEditor {

    fun show(context: Context) {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (context.resources.displayMetrics.density * 16).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val builtIns = ALLOWED_HTTPS_BUILTINS.sorted()
        var extras = readAllowedHttpsExtras(context).sorted().toMutableList()

        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(context).apply {
            addView(body)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }

        val input = EditText(context).apply {
            hint = "api.example.com"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
        }
        val addButton = Button(context).apply { text = "Add" }
        val resetButton = Button(context).apply { text = "Reset extras" }

        fun heading(text: String): TextView = TextView(context).apply {
            this.text = text
            setPadding(0, 12, 0, 6)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

        fun row(host: String, onRemove: (() -> Unit)?): LinearLayout {
            val r = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            r.addView(TextView(context).apply {
                text = host
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                if (onRemove == null) setTextColor(Color.GRAY)
            })
            if (onRemove != null) {
                r.addView(Button(context).apply {
                    text = "Remove"
                    setOnClickListener { onRemove() }
                })
            }
            return r
        }

        fun rebuild() {
            body.removeAllViews()
            body.addView(heading("Built-in (read-only) · ${builtIns.size}"))
            for (h in builtIns) body.addView(row(h, null))
            body.addView(heading("Your extras · ${extras.size}"))
            if (extras.isEmpty()) {
                body.addView(TextView(context).apply {
                    text = "(none)"
                    setTextColor(Color.GRAY)
                })
            }
            for (h in extras.toList()) {
                body.addView(row(h) {
                    extras = (extras - h).toMutableList()
                    writeAllowedHttpsExtras(context, extras)
                    rebuild()
                })
            }
        }

        fun addHost() {
            val raw = input.text?.toString()
            val host = normalizeHost(raw)
            if (host == null) {
                toast(context, "Invalid host: ${raw?.trim().orEmpty()}")
                return
            }
            if (host in ALLOWED_HTTPS_BUILTINS) {
                toast(context, "Already built in: $host")
                input.setText("")
                return
            }
            if (host in extras) {
                toast(context, "Already added: $host")
                input.setText("")
                return
            }
            extras = (extras + host).sorted().toMutableList()
            writeAllowedHttpsExtras(context, extras)
            input.setText("")
            rebuild()
        }

        addButton.setOnClickListener { addHost() }
        resetButton.setOnClickListener {
            extras = mutableListOf()
            writeAllowedHttpsExtras(context, extras)
            rebuild()
        }

        val addRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(addButton)
        }

        /* Splash toggle. Written immediately on toggle, NOT on OK: the loader it
           controls runs before this dialog is ever built, and it sits on the same
           row as OK so the footer keeps one line on a narrow phone. */
        rebuild()
        root.addView(addRow)
        root.addView(resetButton)
        root.addView(scroll)

        val dialog = AlertDialog.Builder(context)
            .setTitle("Allowed HTTPS hosts")
            .setView(root)
            .setPositiveButton("OK", null)
            .show()

        val okButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE) ?: return
        /* Same row as OK, to its left. The row is its own view so its gravity cannot
           drag the OK button away from where setPositiveButton already put it; the
           label gets the slack, so on a narrow phone it ellipsizes and OK never
           wraps to a second line. The switch is written immediately (the loader it
           controls runs before this dialog exists), and the label carries ON/OFF in
           text so the state does not depend on the switch graphic alone. */
        val splashLabel = TextView(context).apply {
            text = splashLabelFor(readSplashAnimation(context))
            setPadding(0, 0, (context.resources.displayMetrics.density * 8).toInt(), 0)
        }
        val splashSwitch = Switch(context).apply { isChecked = readSplashAnimation(context) }
        splashSwitch.setOnCheckedChangeListener { _, on ->
            writeSplashAnimation(context, on)
            splashLabel.text = splashLabelFor(on)
        }
        splashLabel.setOnClickListener { splashSwitch.isChecked = !splashSwitch.isChecked }
        val splashRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(splashLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(splashSwitch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        (okButton.parent as? ViewGroup)?.let { footer ->
            footer.addView(
                splashRow,
                0,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
        }
    }

    private fun splashLabelFor(on: Boolean) =
        "Splash animation · " + if (on) "ON" else "OFF"

    private fun toast(context: Context, msg: String) =
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}
