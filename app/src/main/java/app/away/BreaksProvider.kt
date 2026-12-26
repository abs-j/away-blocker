package app.away

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import java.time.LocalDate

/** Break counts for the last 30 days. Only the signed Life Journal app can read them, and only while sharing is on. */
class BreaksProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, columns: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor {
        val ctx = context!!
        if (callingPackage != "com.abs.lifejournal" ||
            !ctx.packageManager.hasSigningCertificate(Binder.getCallingUid(), JOURNAL, PackageManager.CERT_INPUT_SHA256)
        ) throw SecurityException()
        Prefs.init(ctx) // can be asked before the app has started
        val rows = MatrixCursor(arrayOf("day", "done", "skipped", "snoozed", "streak"))
        if (Prefs.breakOn(BreakOption.SHARE)) {
            val today = LocalDate.now().toEpochDay()
            Stats.lastDays(30).reversed().forEachIndexed { ago, d ->
                rows.addRow(arrayOf<Any>(today - ago, d.breaksDone, d.breaksSkipped, d.breaksSnoozed, if (ago == 0) Prefs.breakRun else 0))
            }
        }
        return rows
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, v: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?): Int = throw UnsupportedOperationException()
    override fun delete(uri: Uri, s: String?, a: Array<String>?): Int = throw UnsupportedOperationException()

    private companion object {
        val JOURNAL = "1c470cd80eb153ff82236fc6f6901156c22e929fba8a18dc911b644c654aec1d".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
