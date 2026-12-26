package com.parchipos.app.access

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import com.parchipos.app.R
import com.parchipos.app.sync.CloudSetup
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.Ui
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.text
import kotlin.concurrent.thread

/**
 * Asks for the PIN of someone in [roles], and runs [then] with who it is and
 * their key. Too many wrong ones lock it for a while ([Manager.lockedOutMs]).
 */
class PinPad(
    private val a: Activity,
    private val title: String,
    private val message: String?,
    private val roles: Set<String>,
    private val then: (CloudSetup.Staff, String) -> Unit,
) {
    private val ui = Handler(Looper.getMainLooper())
    private val pad = a.dp(20)
    private val input = EditText(a).apply {
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        hint = a.getString(R.string.hint_pin)
        Type.size(this, Type.Role.SCREEN)
        gravity = Gravity.CENTER
        letterSpacing = 0.3f
        imeOptions = EditorInfo.IME_ACTION_DONE
        filters = arrayOf(InputFilter.LengthFilter(6))
    }
    private val status = a.text("", Type.Role.META, R.color.danger).apply { setPadding(0, pad / 3, 0, 0) }
    private lateinit var dialog: AlertDialog
    private lateinit var ok: Button

    fun show() {
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            message?.let { addView(a.text(it, Type.Role.TITLE, R.color.ink_soft).apply { setPadding(0, 0, 0, pad / 2) }) }
            addView(input, Ui.fullWidth(a))
            addView(status)
        }
        dialog = AlertDialog.Builder(a)
            .setTitle(title)
            .setView(box)
            .setPositiveButton(R.string.btn_unlock, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        countdown.run()
        ok.setOnClickListener { submit() }
        input.setOnEditorActionListener { _, id, e ->
            if (id == EditorInfo.IME_ACTION_DONE || e?.keyCode == KeyEvent.KEYCODE_ENTER) { submit(); true } else false
        }
        if (input.isEnabled) input.requestFocus()
    }

    private fun enable(on: Boolean) {
        input.isEnabled = on
        ok.isEnabled = on
        if (on) input.requestFocus()
    }

    /** While locked out: says how long, and keeps the button off until then. */
    private val countdown = object : Runnable {
        override fun run() {
            if (!dialog.isShowing) return
            val ms = Manager.lockedOutMs(a)
            if (ms > 0) {
                status.text = a.getString(R.string.pin_locked_out, (ms + 999) / 1000)
                enable(false)
                ui.postDelayed(this, 1000)
            } else if (!input.isEnabled) {
                status.text = ""
                enable(true)
            }
        }
    }

    private fun submit() {
        val pin = input.text.toString()
        if (!Pin.valid(pin)) { status.text = a.getString(R.string.pin_digits); return }
        enable(false)
        status.setTextColor(a.getColor(R.color.ink_soft))
        status.text = a.getString(R.string.pin_checking)
        thread(name = "parchi-pin") {
            val result = Manager.check(a, pin, roles)
            ui.post { if (!a.isFinishing && dialog.isShowing) answer(result) }
        }
    }

    private fun answer(result: Manager.Check) {
        status.setTextColor(a.getColor(R.color.danger))
        when (result) {
            is Manager.Check.Ok -> {
                dialog.dismiss()
                then(result.staff, result.key)
            }
            is Manager.Check.Wrong -> {
                input.setText("")
                enable(true)
                status.text = a.resources.getQuantityString(R.plurals.pin_wrong_left, result.triesLeft, result.triesLeft)
            }
            is Manager.Check.LockedOut -> {
                input.setText("")
                countdown.run()
            }
        }
    }
}
