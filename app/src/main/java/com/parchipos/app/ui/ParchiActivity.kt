package com.parchipos.app.ui

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.parchipos.app.R
import com.parchipos.app.access.AppLock
import com.parchipos.app.access.LockActivity
import com.parchipos.app.access.Manager

/**
 * Every Parchi screen: taps keep the manager unlock and the app lock's idle
 * clock going, and a screen coming up while the app is locked shows the lock
 * first.
 */
abstract class ParchiActivity : Activity() {
    private val lockCheck = Handler(Looper.getMainLooper())
    private val checkLock = object : Runnable {
        override fun run() {
            if (AppLock.locked(this@ParchiActivity)) showLock()
            else lockCheck.postDelayed(this, 15_000)
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        Manager.touch()
        AppLock.touch()
    }

    override fun onResume() {
        super.onResume()
        lockCheck.removeCallbacks(checkLock)
        checkLock.run()
    }

    override fun onPause() {
        super.onPause()
        lockCheck.removeCallbacks(checkLock)
    }

    // ── saving a file ─────────────────────────────────────────────────

    private var pendingCsv: String? = null

    /**
     * Through the system's Save dialog: it lands wherever the shop wants
     * (Downloads, Drive) with no storage permission and no FileProvider.
     */
    protected fun saveCsv(csv: String, name: String) {
        pendingCsv = csv
        val pick = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/csv")
            .putExtra(Intent.EXTRA_TITLE, name)
        try {
            @Suppress("DEPRECATION") startActivityForResult(pick, REQ_SAVE_CSV)
        } catch (_: Exception) {
            toast(getString(R.string.export_no_picker))
        }
    }

    @Deprecated("The platform's own result callback: there is no AndroidX here")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_SAVE_CSV) return
        val csv = pendingCsv
        pendingCsv = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || csv == null) return
        try {
            contentResolver.openOutputStream(uri)!!.use { it.write(csv.toByteArray()) }
            toast(getString(R.string.export_ok))
        } catch (e: Exception) {
            toast(getString(R.string.export_failed, e.message ?: ""))
        }
    }

    private companion object {
        const val REQ_SAVE_CSV = 90
    }

    private fun showLock() {
        startActivity(Intent(this, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
